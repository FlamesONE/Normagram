#pragma once

#include "styles/style_menu_icons.h"
#include "history/history_item_helpers.h"
#include "QtCore/QJsonArray"
#include "apiwrap.h"
#include "api/api_common.h"
#include "data/data_media_types.h"
#include "data/data_channel.h"
#include "data/data_user.h"
#include "data/data_photo.h"
#include "data/data_photo_media.h"
#include "ui/image/image.h"
#include "styles/style_widgets.h"

namespace Memo {
namespace {

void Played(HistoryItem *item) {
	if (!item->isRegular()) return;
	auto &session = item->history()->session();
	const auto ids = MTP_vector<MTPint>(1, MTP_int(item->id));
	AfterOnline(&session, true);
	item->markContentsRead(true);
	if (const auto channel = item->history()->peer->asChannel()) {
		session.api().request(MTPchannels_ReadMessageContents(channel->inputChannel(), ids)).send();
	} else {
		session.api().request(MTPmessages_ReadMessageContents(ids)
		).done([&session, peer = item->history()->peer](const MTPmessages_AffectedMessages &result) {
			session.api().applyAffectedMessages(peer, result);
		}).send();
	}
}

void Repeat(NoteController *c, HistoryItem *item) {
	const auto id = item->fullId();
	const auto send = crl::guard(c, [=] {
		const auto current = c->session().data().message(id);
		if (!current || !current->allowsForward() || current->forbidsSaving()) return;
		const auto thread = current->history()->threadFor(current->topicRootId(), current->sublistPeerId());
		if (!thread) return;
		const auto items = Items{ current };
		if (const auto error = GetErrorForSending(current->history()->peer, {
				.topicRootId = current->topicRootId(),
				.forward = &items,
			})) {
			c->showToast(error.text);
			return;
		}
		auto action = Api::SendAction(thread);
		action.clearDraft = false;
		c->session().api().forwardMessages({
			.items = { current }, .options = Data::ForwardOptions::NoSenderNames,
		}, std::move(action));
	});
	const auto text = item->originalText().text;
	const auto media = item->media();
	if (!media && text.size() < 256) {
		send();
		return;
	}
	const auto description = media ? media->notificationText().text : QString();
	const auto doc = media ? media->document() : nullptr;
	const auto photo = media ? media->photo() : nullptr;
	const auto image = photo ? photo->createMediaView() : nullptr;
	const auto name = doc ? doc->filename() : QString();
	c->show(Box([=](NoteBox box) {
		box->setTitle(Phrase("msg_repeat"));
		if (image) {
			const auto preview = box->addRow(object_ptr<Ui::RpWidget>(box));
			preview->resize(1, style::ConvertScale(180));
			image->wanted(Data::PhotoSize::Large, id);
			preview->paintRequest() | rpl::on_next([=] {
				if (const auto img = image->image(Data::PhotoSize::Large)) {
					auto painter = QPainter(preview);
					const auto size = img->original().size().scaled(preview->size(), Qt::KeepAspectRatio);
					painter.drawImage(QRect((preview->width() - size.width()) / 2, 0, size.width(), size.height()), img->original());
				}
			}, preview->lifetime());
			c->session().downloaderTaskFinished() | rpl::on_next([=] { preview->update(); }, preview->lifetime());
		}
		for (const auto &value : { name.isEmpty() ? description : name, text }) {
			if (!value.isEmpty()) box->addRow(object_ptr<Ui::FlatLabel>(box, value, st::boxLabel));
		}
		box->addButton(Phrase("send_story"), [=] { box->closeBox(); send(); });
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

class OwnMessages final : public std::enable_shared_from_this<OwnMessages> {
public:
	OwnMessages(NoteController *c, History *history) : _window(base::make_weak(c)), _history(history) {}
	void start() {
		const auto self = shared_from_this();
		_window->show(Box([=](NoteBox box) {
			_box = box;
			box->setTitle(Phrase("msg_mine"));
			_label = box->addRow(object_ptr<Ui::FlatLabel>(box, Text("msg_counting"), st::boxLabel));
			box->boxClosing() | rpl::on_next([=] { self->_stopped = true; }, box->lifetime());
			box->addButton(Phrase("msg_stop"), [=] { self->stop(); });
			self->load();
		}));
	}
private:
	void stop() {
		if (_stopped) return;
		_stopped = true;
		if (_box) _box->closeBox();
		if (!_inFlight && _deleting) summary();
	}
	void summary() {
		if (_window) _window->showToast(Text("msg_deleted").arg(_done).arg(_ids.size()));
	}
	void fail() {
		if (_window) _window->showToast(Text("failed"));
		_inFlight = false;
		if (_stopped && _deleting) summary();
		else stop();
	}
	void load() {
		if (!_window || _stopped) return;
		const auto self = shared_from_this();
		auto &session = _window->session();
		session.api().request(MTPmessages_Search(
			MTP_flags(MTPmessages_Search::Flag::f_from_id),
			_history->peer->input(), MTP_string(QString()), session.user()->input(), {}, {}, {},
			MTP_inputMessagesFilterEmpty(), {}, {}, MTP_int(_offset), {}, MTP_int(100), {}, {}, {}
		)).done([self](const MTPmessages_Messages &response) {
			if (!self->_window || self->_stopped) return;
			response.match([&](const MTPDmessages_messagesNotModified &) { self->fail(); }, [&](const auto &d) {
				if (d.vmessages().v.empty()) return self->confirm();
				const auto old = self->_offset;
				for (const auto &message : d.vmessages().v) {
					const auto id = IdFromMessage(message);
					if (!IsServerMsgId(id) || PeerFromMessage(message) != self->_history->peer->id) return self->fail();
					self->_offset = id;
					if (message.type() != mtpc_message) continue;
					const auto &m = message.c_message();
					if (!m.vfrom_id() || peerFromMTP(*m.vfrom_id()) != self->_window->session().userPeerId()) continue;
					if (self->_seen.insert(id).second) self->_ids.push_back(id);
				}
				if (old && self->_offset >= old) return self->fail();
				self->_label->setText(Text("msg_count").arg(Plural(self->_ids.size(), "msgs")));
				self->load();
			});
		}).fail([self] { self->fail(); }).send();
	}
	void confirm() {
		if (_ids.empty()) {
			_window->showToast(Text("msg_count").arg(Plural(0, "msgs")));
			stop();
			return;
		}
		const auto self = shared_from_this();
		_label->setText(Text("msg_delete_confirm").arg(Plural(_ids.size(), "mine")).arg(_history->peer->name()));
		_box->clearButtons();
		_box->addButton(Phrase("remove"), [self] {
			if (self->_deleting || self->_stopped || !self->_window) return;
			self->_deleting = true;
			self->_box->clearButtons();
			self->_box->addButton(Phrase("msg_stop"), [self] { self->stop(); });
			self->erase();
		}, st::attentionBoxButton);
		_box->addButton(Phrase("cancel"), [self] { self->stop(); });
	}
	void erase() {
		if (!_window || _stopped || _done == int(_ids.size())) {
			if (_stopped) summary();
			else stop();
			return;
		}
		_label->setText(Text("msg_deleted").arg(_done).arg(_ids.size()));
		auto ids = QVector<MTPint>();
		for (auto i = _done; i < std::min(_done + 50, int(_ids.size())); ++i) ids.push_back(MTP_int(_ids[i]));
		_inFlight = true;
		const auto self = shared_from_this();
		const auto done = [self, ids](const MTPmessages_AffectedMessages &result) {
			if (!self->_window) return;
			self->_inFlight = false;
			auto &session = self->_window->session();
			session.api().applyAffectedMessages(self->_history->peer, result);
			auto items = Items();
			for (const auto id : ids) {
				if (const auto item = session.data().message(self->_history->peer->id, MsgId(id.v))) items.push_back(item);
			}
			OwnRemoval(items, true);
			session.data().notifyItemsAboutToBeDestroyed(items);
			for (const auto item : items) item->destroy();
			self->_done += int(ids.size());
			self->erase();
		};
		const auto fail = [self] { self->fail(); };
		auto &api = _window->session().api();
		if (const auto channel = _history->peer->asChannel()) {
			api.request(MTPchannels_DeleteMessages(channel->inputChannel(), MTP_vector<MTPint>(ids))).done(done).fail(fail).send();
		} else {
			api.request(MTPmessages_DeleteMessages(MTP_flags(MTPmessages_DeleteMessages::Flag::f_revoke),
				MTP_vector<MTPint>(ids))).done(done).fail(fail).send();
		}
	}
	base::weak_ptr<NoteController> _window;
	History *_history;
	QPointer<Ui::GenericBox> _box;
	QPointer<Ui::FlatLabel> _label;
	std::vector<MsgId> _ids;
	std::set<MsgId> _seen;
	MsgId _offset;
	int _done = 0;
	bool _deleting = false;
	bool _inFlight = false;
	bool _stopped = false;
};

void Actions(Ui::PopupMenu *menu, HistoryItem *item, NoteController *c, Key key) {
	const auto id = item->fullId();
	const auto peer = item->history()->peer;
	const auto group = peer->isChat() || peer->isMegagroup();
	const auto author = item->from();
	const auto media = item->media();
	const auto doc = media ? media->document() : nullptr;
	auto more = std::make_unique<Ui::PopupMenu>(menu, st::popupMenuWithIcons);
	auto target = menu;
	const auto live = [=](auto action) {
		return crl::guard(c, [=] {
			if (const auto current = c->session().data().message(id)) action(current);
		});
	};
	for (const auto entry : Option("message_menu").toArray()) {
		const auto name = entry.toString();
		if (name == u"msg_more") target = more.get();
		else if (name == u"msg_note") target->addAction(Text("msg_note"), crl::guard(c, [=] { EditNote(c, key, id); }), &st::menuIconEdit);
		else if (name == u"msg_remind") target->addAction(Text("msg_remind"), crl::guard(c, [=] { Remind(c, key); }), &st::menuIconSchedule);
		else if (name == u"msg_repeat" && item->allowsForward() && !item->forbidsSaving() && !peer->starsPerMessageChecked()) {
			target->addAction(Text("msg_repeat"), live([=](HistoryItem *current) { Repeat(c, current); }), &st::menuIconRestore);
		} else if (name == u"msg_author" && group && author->isUser()) {
			target->addAction(Text("msg_author"), live([=](HistoryItem *current) { c->searchInChat(current->history(), author); }), &st::menuIconSearch);
		} else if (name == u"msg_mine" && group) {
			target->addAction(Text("msg_mine"), live([=](HistoryItem *current) {
				std::make_shared<OwnMessages>(c, current->history())->start();
			}), &st::menuIconDelete);
		} else if (name == u"create" || name == u"ban" || name == u"details") {
			RuleActions(target, item, name);
		}
	}
	if (doc && (doc->isVoiceMessage() || doc->isVideoMessage()) && !item->out() && HideRead(&c->session(), peer)) {
		more->addAction(Text("msg_heard"), live(Played), &st::menuIconMarkRead);
	}
	if (!more->empty()) menu->addAction(Text("msg_more"), std::move(more), &st::menuIconShowAll);
}

} // namespace
} // namespace Memo
