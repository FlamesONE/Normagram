#pragma once

#include "history/history_item_components.h"
#include "core/application.h"
#include "window/notifications_manager.h"
#include "memo/chats.h"
#include "base/system_unlock.h"
#include "boxes/peer_list_box.h"
#include "data/data_drafts.h"
#include "data/data_folder.h"
#include "dialogs/dialogs_main_list.h"
#include "history/history_item.h"
#include "base/unixtime.h"

namespace Memo {
namespace {

using ChatWindow = Window::SessionController;
using ChatBox = not_null<Ui::GenericBox*>;

Copies::Chat LocalKey(PeerData *peer) {
	return { Id(peer->session().uniqueId()), Id(peer->id.value) };
}

auto LockCache = std::map<Id, std::set<Id>>();

auto &Locks(Id account) {
	auto [i, first] = LockCache.try_emplace(account);
	if (first) {
		Copies::Query q(Database().connection(), "SELECT peer FROM local_chats WHERE account=? AND locked=1", { account });
		while (q.next()) i->second.insert(q.number(0));
	}
	return i->second;
}

auto Grants = std::map<ChatWindow*, PeerData*>();

void WatchAccess(ChatWindow *c) {
	c->activeChatValue() | rpl::on_next([=](Dialogs::Key key) {
		const auto it = Grants.find(c);
		if (it != Grants.end() && it->second != key.peer()) Grants.erase(it);
	}, c->lifetime());
	c->lifetime().add([=] { Grants.erase(c); });
	const auto close = [=](bool locked) {
		if (!locked) return;
		Grants.erase(c);
		if (Locked(c->activeChatCurrent().peer())) {
			c->widget()->ui_hideSettingsAndLayer(anim::type::instant);
			c->showPeerHistory(PeerId());
		}
	};
	Core::App().screenIsLockedValue() | rpl::on_next(close, c->lifetime());
	Core::App().passcodeLockChanges() | rpl::on_next(close, c->lifetime());
}

void Authenticate(ChatWindow *c, Fn<void()> success) {
	base::SuggestSystemUnlock(c->widget(), Text("chat_auth"),
		crl::guard(c, [=](base::SystemUnlockResult result) {
			if (result == base::SystemUnlockResult::Success && !Core::App().passcodeLocked() && !Core::App().screenIsLocked()) success();
		}));
}

void ChangeLock(ChatWindow *c, PeerData *peer) {
	const auto lock = !Locked(peer);
	const auto change = crl::guard(c, [=] {
		Authenticate(c, [=] {
			const auto key = LocalKey(peer);
			Copies::Query q(Database().connection(),
				"INSERT INTO local_chats(account,peer,locked) VALUES(?,?,?) ON CONFLICT(account,peer) DO UPDATE SET locked=excluded.locked", key);
			q.bind(lock ? 1 : 0);
			if (q.next() || !q.done()) {
				c->showToast(Text("failed"));
				return;
			}
			if (lock) Locks(key.account).insert(key.peer);
			else Locks(key.account).erase(key.peer);
			if (const auto h = peer->owner().historyLoaded(peer->id)) {
				h->updateChatListEntry();
				if (lock) Core::App().notifications().clearFromHistory(h);
			}
			c->showToast(Text(lock ? "chat_locked" : "chat_unlocked"));
			if (lock && c->activeChatCurrent().peer() == peer) c->showBackFromStack();
		});
	});
	if (!lock) return change();
	base::SystemUnlockStatus(true) | rpl::filter([](auto status) { return status.known; })
		| rpl::take(1) | rpl::on_next(crl::guard(c, [=](base::SystemUnlockAvailability status) {
			if (!status.available || !status.withBiometrics) {
				c->showToast(Text("chat_no_touch"));
				return;
			}
			c->show(Ui::MakeConfirmBox({ .text = Text("chat_notice"), .confirmed = change,
				.confirmText = Text("chat_lock") }));
		}), c->lifetime());
}

class DraftList final : public PeerListController {
public:
	explicit DraftList(ChatWindow *c) : _window(c) {}
	Main::Session &session() const override { return _window->session(); }
	void prepare() override {
		const auto append = [&](not_null<Dialogs::MainList*> list) {
			for (const auto &row : list->indexed()->all()) {
				const auto h = row->history();
				if (!h || Locked(h->peer) || (Data::DraftIsNull(h->localDraft({}, {}))
					&& Data::DraftIsNull(h->cloudDraft({}, {})))) continue;
				delegate()->peerListAppendRow(std::make_unique<PeerListRow>(h->peer));
			}
		};
		append(session().data().chatsList());
		if (const auto folder = session().data().folderLoaded(Data::Folder::kId)) append(folder->chatsList());
		delegate()->peerListSetSearchMode(PeerListSearchMode::Enabled);
		if (!delegate()->peerListFullRowsCount()) setDescriptionText(Text("chat_no_drafts"));
		delegate()->peerListRefreshRows();
	}
	void rowClicked(not_null<PeerListRow*> row) override {
		_window->showPeerHistory(row->peer());
	}
private:
	ChatWindow *_window;
};

} // namespace

bool Locked(PeerData *peer) {
	if (!peer) return false;
	const auto key = LocalKey(peer);
	return Locks(key.account).contains(key.peer);
}

bool GuardChat(ChatWindow *c, PeerData *peer, Fn<void()> open) {
	if (!Locked(peer)) return false;
	if (Core::App().screenIsLocked() || Core::App().passcodeLocked()) return true;
	if (const auto i = Grants.find(c); i != Grants.end() && i->second == peer) return false;
	Authenticate(c, [=] {
		Grants[c] = peer;
		open();
		crl::on_main(c, [=] {
			if (c->activeChatCurrent().peer() != peer && Grants.contains(c) && Grants.at(c) == peer) Grants.erase(c);
		});
	});
	return true;
}

bool ProtectedSource(const HistoryItem *item) {
	if (!item) return false;
	const auto h = item->history();
	const auto external = [&](PeerData *peer) { return peer && peer != h->peer && Locked(peer); };
	if (const auto f = item->Get<HistoryMessageForwarded>()) {
		if (external(f->savedFromPeer) || external(f->originalSender)) return true;
	}
	const auto reply = item->Get<HistoryMessageReply>();
	return reply && reply->externalPeerId() && external(h->owner().peer(reply->externalPeerId()));
}

bool Unanswered(HistoryItem *item) {
	if (!item || item->out() || !item->isRegular() || !item->history()->peer->isUser()
		|| item->history()->peer->isSelf() || item->history()->peer->isBot()) return false;
	const auto hours = Option("unanswered_hours").toInt();
	return hours && base::unixtime::now() - item->date() >= hours * 3600;
}

void Person(ChatWindow *c, PeerData *peer) {
	c->show(Box([=](ChatBox box) {
		const auto key = LocalKey(peer);
		Copies::Query q(Database().connection(), "SELECT note FROM local_chats WHERE account=? AND peer=?", key);
		const auto text = q.next() ? QString::fromStdString(q.text(0)) : QString();
		box->setTitle(Phrase("chat_person"));
		const auto field = box->addRow(object_ptr<Ui::InputField>(box, st::settingsDeviceName,
			Ui::InputField::Mode::MultiLine, Phrase("chat_device"), text));
		field->setMaxLength(4096);
		box->setFocusCallback([=] { field->setFocusFast(); });
		box->addButton(Phrase("save"), [=] {
			Copies::Query save(Database().connection(),
				"INSERT INTO local_chats(account,peer,note) VALUES(?,?,?) ON CONFLICT(account,peer) DO UPDATE SET note=excluded.note", key);
			save.bind(field->getLastText().trimmed().toStdString());
			if (save.next() || !save.done()) c->showToast(Text("failed"));
			else box->closeBox();
		});
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void Drafts(ChatWindow *c) {
	Core::App().materializeLocalDrafts();
	c->show(Box<PeerListBox>(std::make_unique<DraftList>(c), [](not_null<PeerListBox*> box) {
		box->setTitle(Phrase("chat_drafts"));
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

} // namespace Memo
