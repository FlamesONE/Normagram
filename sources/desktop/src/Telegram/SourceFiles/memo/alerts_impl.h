#pragma once

#include "memo/alerts.h"
#include "memo/archive.h"
#include "memo/options.h"
#include "memo/strings.h"
#include "memo/chats.h"
#include "memo/search.h"
#include <QtCore/QTimer>
#ifdef Q_OS_MAC
#include "platform/mac/notifications_manager_mac.h"
#include "platform/mac/notifications_manager_mac_un.h"
#endif

namespace Memo {
namespace {

enum class Event { Deleted, Edited, Online, Kept };

void Post(PeerData *peer, Event event, int count) {
#ifdef Q_OS_MAC
	auto &system = Core::App().notifications();
	auto &manager = system.manager();
	auto &session = peer->session();
	const auto &settings = Core::App().settings();
	if (Platform::Notifications::LocalAlertMuted() || !settings.desktopNotify() || Core::Quitting() || manager.skipToast()
		|| (!system.accountSelected(&session) && (&session.account() != &Core::App().domain().active()
			|| system.otherAccountSelected(&session)))) return;
	const auto notify = &session.data().notifySettings();
	if (event != Event::Kept && (notify->muteUnknown(peer) || notify->isMuted(peer))) return;
	auto options = manager.getNotificationOptions(nullptr, Data::ItemNotificationType::Message);
	if (Locked(peer)) {
		options.hideNameAndPhoto = true;
		options.hideMessageText = true;
	}
	const auto hidden = options.hideMessageText;
	const auto name = peer->name();
	const auto message = hidden ? Text("a_new")
		: event == Event::Online ? Text("a_online").arg(name)
		: event == Event::Edited ? Text("a_edited").arg(name)
		: count > 1 ? Text("a_many").arg(name, Plural(count, "msgs"))
		: Text("a_deleted").arg(name);
	auto info = Window::Notifications::NativeManager::NotificationInfo{
		.peer = peer,
		.title = options.hideNameAndPhoto ? u"Normagram"_q : name,
		.message = message,
		.options = options,
	};
	if (event != Event::Kept && settings.soundNotify() && !notify->sound(peer).none) {
		info.sound = [=] {
			static auto cache = Media::Audio::LocalCache();
			const auto bytes = [=] { return Core::App().notifications().lookupSoundBytes(&peer->owner(), 0); };
			return cache.sound(0, bytes, bytes);
		};
	}
	auto view = peer->createUserpicView();
	if (const auto modern = dynamic_cast<Platform::Notifications::UNManager*>(&manager)) {
		modern->showLocal(std::move(info), view);
	} else if (const auto old = dynamic_cast<Platform::Notifications::Manager*>(&manager)) {
		old->showLocal(std::move(info), view);
	}
#endif
}

void Queue(History *history, MsgId id, Event event) {
	using Batch = std::pair<History*, Event>;
	static auto batches = std::map<Batch, std::set<MsgId>>();
	const auto key = Batch(history, event);
	auto &ids = batches[key];
	if (!ids.insert(id).second || ids.size() > 1) return;
	QTimer::singleShot(750, [=, weak = base::make_weak(history)] {
		const auto count = int(batches.extract(key).mapped().size());
		if (const auto h = weak.get()) {
			const auto active = event == Event::Kept
				? Enabled("keep_deleted_notification")
				: ChatFlag(h->peer, event == Event::Edited ? "notify_edited" : "notify_deleted");
			if (active) Post(h->peer, event, count);
		}
	});
}

auto PendingAlerts = std::set<Key>();

} // namespace

bool Beacon(HistoryItem *item) {
	const auto peer = item->history()->peer;
	if (item->out() || !item->isRegular() || (!peer->isChat() && !peer->isMegagroup())
		|| item->from()->isBlocked() || item->isService()) return false;
	const auto words = Option("beacon_words").toString();
	if (words.trimmed().isEmpty()) return false;
	const auto text = Fold(item->originalText().text);
	for (auto word : words.split(',', Qt::SkipEmptyParts)) {
		word = Fold(word.trimmed());
		if (word.isEmpty()) continue;
		const auto boundary = [&](int i) {
			return i < 0 || i >= text.size() || (!text[i].isLetterOrNumber() && text[i] != '_');
		};
		for (auto pos = text.indexOf(word); pos >= 0; pos = text.indexOf(word, pos + 1)) {
			if (boundary(pos - 1) && boundary(pos + word.size())) return true;
		}
	}
	return false;
}

void Online(UserData *user) {
	if (user->isContact() && !user->isSelf() && user->lastseen().isOnline(base::unixtime::now())
		&& ChatFlag(user, "notify_online")) Post(user, Event::Online, 1);
}

void ChangedMessage(History *history, MsgId id, bool edited) {
	if (ChatFlag(history->peer, edited ? "notify_edited" : "notify_deleted")) {
		Queue(history, id, edited ? Event::Edited : Event::Deleted);
	}
}

void Removing(HistoryItem *item) {
	const auto history = item->history();
	if (ChatFlag(history->peer, "notify_deleted")) {
		Queue(history, item->id, Event::Deleted);
	} else if (Enabled("keep_deleted_notification")) {
		const auto key = Identity(history, item->id);
		PendingAlerts.insert(key);
		QTimer::singleShot(3000, [=] { PendingAlerts.erase(key); });
	}
}

Fn<void()> KeepDelivered(HistoryItem *item) {
	const auto h = item->history();
	if (!PendingAlerts.erase(Identity(h, item->id))) return nullptr;
	return crl::guard(h, [=, id = item->id] { Queue(h, id, Event::Kept); });
}

} // namespace Memo
