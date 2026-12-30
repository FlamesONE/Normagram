#include "memo/story_mode.h"
#include "memo/ghost_controls.h"
#include "memo/strings.h"
#include "memo/ghost.h"
#include "ui/layers/generic_box.h"
#include "ui/widgets/labels.h"
#include "ui/widgets/checkbox.h"
#include "styles/style_boxes.h"
#include "styles/style_layers.h"
#include <QtCore/QTimer>
#include <set>

#include "api/api_common.h"
#include "apiwrap.h"
#include "base/unixtime.h"
#include "core/application.h"
#include "data/data_channel.h"
#include "data/data_session.h"
#include "data/data_story.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_account.h"
#include "main/main_domain.h"
#include "main/main_session.h"
#include "media/view/media_view_open_common.h"
#include "memo/timeline.h"
#include "storage/storage_account.h"
#include "ui/boxes/confirm_box.h"
#include "window/window_controller.h"
#include "window/window_session_controller.h"

namespace Memo {
namespace {

Main::Session *Active() {
	auto &domain = Core::App().domain();
	return (domain.started() && domain.active().sessionExists())
		? &domain.active().session()
		: nullptr;
}

QString Account(Main::Session *session) {
	return QString::number(session->userId().bare);
}

std::string ReadKey(History *history, MsgId topic) {
	return "normagram_read_" + std::to_string(history->peer->id.value)
		+ "_" + std::to_string(topic.bare);
}

MsgId LocalRead(History *history, MsgId topic) {
	if (!HideRead(&history->session(), history->peer)) {
		return 0;
	}
	return history->session().local().readPref<QByteArray>(
		ReadKey(history, topic)).toLongLong();
}

} // namespace

Ghost Mode(Main::Session *session) {
	const auto &settings = Preferences();
	if (session && settings.perAccount) {
		const auto i = settings.accounts.find(Account(session));
		if (i != settings.accounts.end()) {
			return i->second;
		}
	}
	return settings.ghost;
}

QString ExceptionKey(PeerData *peer) {
	return Account(&peer->session()) + '/' + QString::number(peer->id.value);
}

Receipt Exception(PeerData *peer, const char *kind) {
	if (!peer) {
		return Receipt::Default;
	}
	const auto value = Option("exclusions").toObject()
		.value(ExceptionKey(peer)).toObject().value(QLatin1String(kind));
	return value == u"always"_q ? Receipt::Always
		: value == u"never"_q ? Receipt::Never : Receipt::Default;
}

bool HideRead(Main::Session *session, PeerData *peer) {
	const auto mode = Mode(session);
	return Suppress(mode.enabled && mode.hide_read, Exception(peer, "read"));
}

bool HideTyping(Main::Session *session, PeerData *peer) {
	const auto mode = Mode(session);
	return Suppress(mode.enabled && mode.hide_typing, Exception(peer, "typing"));
}

bool HideStory(Main::Session *session) {
	if (const auto i = Viewing.find(session); i != Viewing.end()) return i->second;
	const auto mode = Mode(session);
	return session->data().stories().incognito() || (mode.enabled && mode.hide_story_views);
}

bool HideOnline(Main::Session *session) {
	const auto mode = Mode(session);
	return mode.enabled && mode.hide_online;
}

bool Silent(Main::Session *session) {
	const auto mode = Mode(session);
	return mode.silent == SilentMode::Always
		|| (mode.enabled && mode.silent == SilentMode::Ghost);
}

rpl::producer<QString> ToggleText(Main::Session *session) {
	auto changes = rpl::merge(
		Phrase("ghost_on") | rpl::skip(1) | rpl::to_empty,
		Changes(),
		Core::App().domain().activeSessionChanges() | rpl::to_empty);
	return rpl::single() | rpl::then(std::move(changes)) | rpl::map([=] {
		const auto enabled = Mode(session ? session : Active()).enabled;
		return Text(enabled ? "ghost_off" : "ghost_on");
	});
}

void Toggle(Main::Session *session) {
	if (!session) {
		session = Active();
	}
	if (!session) {
		return;
	}
	if (!SetGhost(session, !Mode(session).enabled)) {
		LOG(("Normagram: cannot save ghost settings."));
	}
}

SendDate::SendDate(const Api::SendOptions &options)
: date(options.scheduled)
, automatic(options.automaticSchedule && date) {
}

SendDate::operator MTPint() const {
	return MTP_int(DeliveryTime(base::unixtime::now(), date, automatic));
}

bool ScheduleRejected(const QString &error) {
	return error == u"SCHEDULE_TOO_MUCH"_q
		|| error == u"SCHEDULE_BOT_NOT_ALLOWED"_q
		|| error == u"SCHEDULE_DATE_INVALID"_q
		|| error == u"SCHEDULE_DATE_TOO_LATE"_q
		|| error == u"SCHEDULE_NOT_ALLOWED"_q;
}

void ConfigureSend(History *history, Api::SendOptions &options) {
	const auto mode = Mode(&history->session());
	if (options.shortcutId || options.welcomeTemplate) {
		return;
	}
	if (Silent(&history->session())) {
		options.silent = true;
	}
	const auto peer = history->peer;
	if (mode.enabled && mode.schedule_messages && !options.scheduled && !options.suggest
		&& !options.ttlSeconds && !peer->isSelf() && !peer->isBot()
		&& !peer->isServiceUser() && !peer->isMonoforum() && !peer->isRepliesChat()
		&& !peer->starsPerMessageChecked()) {
		options.automaticSchedule = true;
		options.scheduled = DeliveryTime(base::unixtime::now(), 0, true);
	}
}

QString ReadLabel() {
	return Text("read_server");
}

Fn<void()> ManualRead(Data::Thread *thread) {
	const auto weak = base::make_weak(thread);
	return [=] {
		if (const auto strong = weak.get()) {
			const auto history = strong->owningHistory();
			ReadServer(history, history->msgIdForRead(), strong->topicRootId());
		}
	};
}

bool PendingRead(History *history) {
	return LocalRead(history, 0) > 0;
}

void ReadServer(History *history, MsgId till, MsgId topic) {
	if (!IsServerMsgId(till)) {
		return;
	}
	AfterOnline(&history->session(), true);
	auto &api = history->session().api();
	const auto peer = history->peer;
	const auto recorded = [=] {
		if (const auto h = peer->owner().historyLoaded(peer->id); h && LocalRead(h, topic) <= till) {
			peer->session().local().writePref<QByteArray>(ReadKey(h, topic), QByteArray());
		}
		RecordActivity(&peer->session(), Text("g_seen").arg(peer->name()));
	};
	if (topic && topic != 1) {
		api.request(MTPmessages_ReadDiscussion(
			peer->input(), MTP_int(topic), MTP_int(till))).done(recorded).send();
	} else if (const auto channel = peer->asChannel()) {
		api.request(MTPchannels_ReadHistory(
			channel->inputChannel(), MTP_int(till))).done(recorded).send();
	} else {
		api.request(MTPmessages_ReadHistory(
			peer->input(), MTP_int(till)
		)).done([=](const MTPmessages_AffectedMessages &result) {
			recorded();
			peer->session().api().applyAffectedMessages(peer, result);
		}).send();
	}
}

bool ReassertOnline(Main::Session *session) {
	const auto mode = Mode(session);
	return !mode.enabled || !mode.offline_after_online;
}

std::string StoryKey(PeerId peer) {
	return "normagram_story_" + std::to_string(peer.value);
}

StoryId StoryTill(Main::Session *session, PeerId peer, StoryId server) {
	return std::max(server, session->local().readPref<QByteArray>(StoryKey(peer)).toInt());
}

void StoreStory(Main::Session *session, FullStoryId id) {
	if (id.story > StoryTill(session, id.peer, 0)) {
		session->local().writePref<QByteArray>(
			StoryKey(id.peer), QByteArray::number(id.story));
	}
}

void AfterOnline(Main::Session *session, bool online) {
	const auto mode = Mode(session);
	static auto pending = std::set<Main::Session*>();
	if (!online || !mode.enabled || !mode.offline_after_online
		|| !pending.emplace(session).second) {
		return;
	}
	QTimer::singleShot(300, [session, weak = base::make_weak(session)] {
		pending.erase(session);
		if (weak) {
			const auto current = Mode(session);
			if (current.enabled && current.offline_after_online) {
				session->api().request(MTPaccount_UpdateStatus(MTP_bool(true))).send();
			}
		}
	});
}

void AfterAction(Main::Session *session, FullMsgId id, bool poll) {
	const auto mode = Mode(session);
	if (!mode.enabled || !(poll ? mode.read_after_poll : mode.read_after_reaction)) {
		return;
	}
	const auto item = session->data().message(id);
	if (item && item->isRegular() && mode.hide_read
		&& Exception(item->history()->peer, "read") == Receipt::Default) {
		WarnRead(session);
		ReadServer(item->history(), id.msg, item->history()->isForum() ? item->topicRootId() : MsgId());
	}
}

void AfterSend(HistoryItem *item) {
	const auto mode = Mode(&item->history()->session());
	if (mode.enabled && mode.hide_read && mode.read_after_reply
		&& Exception(item->history()->peer, "read") == Receipt::Default
		&& item->isRegular() && item->out()) {
		const auto history = item->history();
		const auto root = history->isForum() ? item->topicRootId() : MsgId();
		WarnRead(&history->session());
		ReadServer(history, item->id, root);
	}
}

void RememberRead(History *history, MsgId till, MsgId topic) {
	if (IsServerMsgId(till) && till > LocalRead(history, topic)) {
		history->session().local().writePref<QByteArray>(
			ReadKey(history, topic), QByteArray::number(till.bare));
	}
}

void RestoreRead(History *history, MsgId top) {
	const auto till = LocalRead(history, 0);
	if (till && till > history->inboxReadTillId()) {
		const auto remaining = history->countStillUnreadLocal(till);
		history->setInboxReadTill(till);
		if (history->folderKnown() && (top <= till || remaining)) {
			history->setUnreadCount((top <= till) ? 0 : *remaining);
		}
	}
}

void RestoreTopic(History *history, MsgId topic, MsgId &till, std::optional<int> &count) {
	const auto local = LocalRead(history, topic);
	if (local > till) {
		till = local;
		count = std::nullopt;
	}
}

bool AskStory(Media::View::OpenRequest &request) {
	const auto story = request.story();
	const auto controller = request.controller();
	if (!story) {
		return false;
	}
	const auto session = &story->session();
	const auto decision = StoryDecision(Mode(session), story->peer()->isSelf());
	if (const auto i = Viewing.find(session); i != Viewing.end()) {
		request.incognito = i->second;
		return false;
	}
	const auto continuing = session->data().stories().incognito();
	if (continuing || decision != StoryMode::Ask || !controller) {
		request.incognito = continuing || decision != StoryMode::Open;
		return false;
	}
	const auto id = story->fullId();
	const auto context = request.storiesContext();
	controller->show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("open_story"));
		box->addRow(object_ptr<Ui::FlatLabel>(box, Phrase("private_hint"), st::boxLabel));
		box->addSkip(style::ConvertScale(12));
		const auto remember = box->addRow(object_ptr<Ui::Checkbox>(box, Phrase("remember_view")));
		const auto open = crl::guard(controller, [=](StoryMode choice) {
			if (remember->checked()) {
				auto s = Preferences();
				auto mode = Mode(session);
				mode.stories = choice;
				if (s.perAccount) {
					s.accounts[Account(session)] = mode;
				} else {
					s.ghost = mode;
				}
				if (!SaveSettings(s)) {
					controller->showToast(Text("failed"));
				}
			}
			box->closeBox();
			if (const auto found = session->data().stories().lookup(id)) {
				auto next = Media::View::OpenRequest(controller, *found, context);
				next.incognito = (choice == StoryMode::Incognito);
				controller->window().openInMediaView(std::move(next), true);
			}
		});
		box->addButton(Phrase("private_view"), [=] { open(StoryMode::Incognito); });
		box->addButton(Phrase("public_view"), [=] { open(StoryMode::Open); });
	}));
	return true;
}

} // namespace Memo
