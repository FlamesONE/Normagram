#pragma once

#include "memo/chats.h"
#include "memo/notes.h"
#include "memo/copy_store.h"
#include "ui/boxes/choose_date_time.h"
#include "window/notifications_manager.h"

namespace Memo {
namespace {

using NoteController = Window::SessionController;
using NoteBox = not_null<Ui::GenericBox*>;

auto NoteScope(Key key) {
	return Copies::Chat{ key.account, key.peer };
}

auto &NoteIndex(Id account) {
	static auto accounts = std::map<Id, std::set<Key>>();
	const auto [i, added] = accounts.try_emplace(account);
	if (added) {
		Copies::Query q(Database().connection(),
			"SELECT peer,mid FROM message_notes WHERE account=? AND note<>''", { account });
		while (q.next()) i->second.insert({ account, q.number(0), q.number(1) });
	}
	return i->second;
}

bool WriteNote(Key key, QString text, qint64 due = -1) {
	Copies::Query q(Database().connection(), due < 0
		? "INSERT INTO message_notes(account,peer,mid,note) VALUES(?,?,?,?) ON CONFLICT(account,peer,mid) DO UPDATE SET note=excluded.note"
		: "INSERT INTO message_notes(account,peer,mid,due) VALUES(?,?,?,?) ON CONFLICT(account,peer,mid) DO UPDATE SET due=excluded.due",
		NoteScope(key));
	q.bind(key.message);
	if (due < 0) q.bind(text.toStdString());
	else q.bind(due);
	if (q.next() || !q.done()) return false;
	if (due >= 0) ReminderChanges.fire({});
	if (due < 0) {
		if (text.isEmpty()) NoteIndex(key.account).erase(key);
		else NoteIndex(key.account).insert(key);
	}
	if (text.isEmpty()) {
		Copies::Query remove(Database().connection(),
			"DELETE FROM message_notes WHERE account=? AND peer=? AND mid=? AND note='' AND due=0", NoteScope(key));
		remove.bind(key.message);
		return !remove.next() && remove.done();
	}
	return true;
}

void OpenNote(NoteController *c, Key key) {
	c->showPeerHistory(PeerId(uint64(key.peer)), Window::SectionShow::Way::Forward, MsgId(key.message));
}

void EditNote(NoteController *c, Key key, FullMsgId local) {
	c->show(Box([=](NoteBox box) {
		box->setTitle(Phrase("msg_note"));
		const auto old = LocalNote(key);
		const auto input = box->addRow(object_ptr<Ui::InputField>(
			box, st::settingsDeviceName, Ui::InputField::Mode::MultiLine, Phrase("msg_note"), old));
		input->setMaxLength(4096);
		box->setFocusCallback([=] { input->setFocusFast(); });
		const auto save = [=](QString value) {
			if (!WriteNote(key, value.trimmed())) {
				c->showToast(Text("failed"));
				return;
			}
			if (const auto item = c->session().data().message(local)) c->session().data().requestItemViewRefresh(item);
			box->closeBox();
		};
		box->addButton(Phrase("save"), [=] { save(input->getLastText()); });
		if (!old.isEmpty()) box->addLeftButton(Phrase("msg_forget"), [=] { save({}); });
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void Remind(NoteController *c, Key key) {
	c->show(Box([=](NoteBox box) {
		box->setTitle(Phrase("msg_remind"));
		const auto now = QDateTime::currentDateTime();
		auto evening = QDateTime(now.date(), QTime(19, 0));
		if (evening <= now) evening = evening.addDays(1);
		const auto save = crl::guard(c, [=](qint64 when) {
			if (!WriteNote(key, {}, when)) c->showToast(Text("failed"));
			else if (when) c->showToast(Text("msg_scheduled").arg(
				QLocale().toString(QDateTime::fromSecsSinceEpoch(when), QLocale::ShortFormat)));
		});
		const auto add = [=](const char *title, qint64 when) {
			::Settings::AddButtonWithIcon(box->verticalLayout(), Phrase(title), st::settingsButtonNoIcon
			)->addClickHandler([=] { save(when); box->closeBox(); });
		};
		add("msg_hour", now.addSecs(3600).toSecsSinceEpoch());
		add("msg_tonight", evening.toSecsSinceEpoch());
		add("msg_tomorrow", QDateTime(now.date().addDays(1), QTime(9, 0)).toSecsSinceEpoch());
		::Settings::AddButtonWithIcon(box->verticalLayout(), Phrase("msg_custom"), st::settingsButtonNoIcon
		)->addClickHandler([=] {
			c->show(Box([=](NoteBox choose) {
				Ui::ChooseDateTimeBox(choose, {
					.title = Phrase("msg_remind"), .submit = Phrase("save"),
					.done = [=](TimeId time) { save(time); choose->closeBox(); },
					.min = [] { return TimeId(QDateTime::currentSecsSinceEpoch() + 1); },
					.time = TimeId(now.addSecs(3600).toSecsSinceEpoch()),
				});
			}));
		});
		Copies::Query q(Database().connection(),
			"SELECT due FROM message_notes WHERE account=? AND peer=? AND mid=? AND due>0", NoteScope(key));
		q.bind(key.message);
		if (q.next()) add("msg_unschedule", 0);
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

} // namespace

QString LocalNote(Key key) {
	if (!NoteIndex(key.account).contains(key)) return {};
	Copies::Query q(Database().connection(),
		"SELECT note FROM message_notes WHERE account=? AND peer=? AND mid=?", NoteScope(key));
	q.bind(key.message);
	return q.next() ? QString::fromStdString(q.text(0)) : QString();
}

bool HasNote(HistoryItem *item) {
	const auto id = Original(item);
	if (!id && !item->isRegular()) return false;
	const auto key = Identity(item->history(), id ? id : item->id);
	return NoteIndex(key.account).contains(key);
}

void Notes(NoteController *c) {
	c->show(Box([=](NoteBox box) {
		box->setTitle(Phrase("msg_notes"));
		const auto field = box->addRow(object_ptr<Ui::InputField>(box, st::settingsDeviceName, Phrase("search")));
		const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
		const auto account = Id(c->session().uniqueId());
		const auto update = [=] {
			list->clear();
			const auto query = field->getLastText().trimmed();
			Copies::Query q(Database().connection(),
				"SELECT peer,mid,note FROM message_notes WHERE account=?1 AND note<>'' AND peer NOT IN (SELECT peer FROM local_chats WHERE account=?1 AND locked=1) ORDER BY rowid DESC", { account });
			while (q.next()) {
				const auto key = Key{ account, q.number(0), q.number(1) };
				const auto text = QString::fromStdString(q.text(2));
				if (!text.contains(query, Qt::CaseInsensitive)) continue;
				const auto peer = c->session().data().peer(PeerId(uint64(key.peer)));
				if (Locked(peer)) continue;
				const auto title = peer->name().isEmpty() ? text : peer->name() + u" · "_q + text;
				::Settings::AddButtonWithIcon(list, rpl::single(title.simplified()), st::settingsButtonNoIcon
				)->addClickHandler([=] { box->closeBox(); OpenNote(c, key); });
			}
			if (!list->count()) list->add(object_ptr<Ui::FlatLabel>(list,
				Text(query.isEmpty() ? "ng_no_notes" : "ng_search_none"), st::boxLabel));
		};
		field->changes() | rpl::on_next(update, field->lifetime());
		update();
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

bool HasReminders(Id account) {
	Copies::Query q(Database().connection(),
		"SELECT 1 FROM message_notes WHERE account=? AND due>0 LIMIT 1", { account });
	return q.next() || !q.done();
}

void CheckReminders(NoteController *c) {
	if (Core::App().passcodeLocked()) return;
	const auto account = Id(c->session().uniqueId());
	Copies::Query q(Database().connection(),
		"SELECT peer,mid FROM message_notes WHERE account=?1 AND peer NOT IN (SELECT peer FROM local_chats WHERE account=?1 AND locked=1) AND due>0 AND due<=CAST(strftime('%s','now') AS INTEGER) ORDER BY due LIMIT 1", { account });
	if (!q.next()) return;
	const auto key = Key{ account, q.number(0), q.number(1) };
	if (Locked(c->session().data().peer(PeerId(uint64(key.peer)))) || !WriteNote(key, {}, 0)) return;
	const auto id = FullMsgId(PeerId(uint64(key.peer)), MsgId(key.message));
	if (const auto item = c->session().data().message(id)) {
		Core::App().notifications().manager().showNotification({ .item = item });
	}
	c->showToast({
		.text = Ui::Text::Link(Text("msg_due") + u" · "_q + c->session().data().peer(id.peer)->name()),
		.filter = [=, weak = base::make_weak(c)](const auto &...) {
			if (weak) OpenNote(c, key);
			return false;
		},
		.duration = 15000,
	});
}

} // namespace Memo
