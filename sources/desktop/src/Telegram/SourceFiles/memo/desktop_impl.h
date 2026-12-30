#pragma once

#include "memo/desktop.h"
#include "memo/strings.h"
#include "memo/panel.h"
#include "window/window_controller.h"
#include <QtCore/QProcess>
#include <QtWidgets/QApplication>
#include <QtWidgets/QLineEdit>
#include <QtWidgets/QTextEdit>

namespace Memo {
namespace {

bool Streaming = false;

void VisitChats(Window::SessionController *c, int limit, Fn<bool(History*)> visit) {
	const auto scan = [&](not_null<Dialogs::MainList*> list) {
		for (const auto &row : list->indexed()->all()) {
			if (!limit) break;
			if (const auto h = row->history(); h && !Locked(h->peer) && visit(h)) --limit;
		}
	};
	scan(c->session().data().chatsList());
	if (const auto archive = c->session().data().folderLoaded(Data::Folder::kId)) scan(archive->chatsList());
}

} // namespace

void QuickLook(QString path) {
	if (!path.isEmpty() && QFileInfo(path).isFile() && !QFileInfo(path).isSymLink()) {
		QProcess::startDetached(u"/usr/bin/qlmanage"_q, { u"-p"_q, path });
	}
}

void ToggleStream() {
	Stream(Streaming = !Streaming);
	if (const auto window = Core::App().activeWindow()) {
		if (const auto c = window->sessionController()) c->showToast(Text("stream_mode") + u" · "_q + Text(Streaming ? "ng_on" : "ng_off"));
	}
}

void OfferStream() {
	if (Streaming) return;
	const auto window = Core::App().activeWindow();
	const auto c = window ? window->sessionController() : nullptr;
	if (!c) return;
	c->show(Ui::MakeConfirmBox({
		.text = Text("stream_offer") + '\n' + Text("stream_info"),
		.confirmed = [] { if (!Streaming) ToggleStream(); },
		.confirmText = Text("ng_on"),
	}));
}

void RecentChats(Fn<void(QString, Fn<void()>)> add) {
	const auto window = Core::App().activePrimaryWindow();
	const auto c = window ? window->sessionController() : nullptr;
	if (!c || Core::App().passcodeLocked() || Core::App().screenIsLocked()) return;
	VisitChats(c, 4, [=](History *h) {
		const auto id = h->peer->id;
		add(h->peer->name(), crl::guard(c, [=] {
			c->window().activate();
			c->showPeerHistory(id);
		}));
		return true;
	});
}

void JumpBox(Window::SessionController *c) {
	if (Core::App().passcodeLocked() || Core::App().screenIsLocked()) return;
	c->show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("jump_box"));
		const auto field = box->addRow(object_ptr<Ui::InputField>(box, st::settingsDeviceName, Phrase("search")));
		const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
		const auto first = box->lifetime().make_state<Fn<void()>>();
		const auto entries = Entries(c);
		const auto update = [=] {
			list->clear();
			*first = nullptr;
			const auto terms = Terms(field->getLastText());
			const auto matches = [&](QString value) {
				const auto words = Terms(value);
				return ranges::all_of(terms, [&](const QString &word) {
					return ranges::any_of(words, [&](const QString &candidate) { return candidate.startsWith(word); });
				});
			};
			const auto add = [&](QString label, Fn<void()> action) {
				const auto run = [=] { box->closeBox(); action(); };
				if (!*first) *first = run;
				::Settings::AddButtonWithIcon(list, rpl::single(label), st::settingsButtonNoIcon)->addClickHandler(run);
			};
			VisitChats(c, 6, [&](History *history) {
				const auto peer = history->peer;
				if (!matches(peer->name() + ' ' + peer->username())) return false;
				add(peer->name(), [=] { c->showPeerHistory(peer->id); });
				return true;
			});
			if (matches(Text("home"))) add(Text("home"), [=] { c->showSettings(PanelId()); });
			if (matches(Text("enabled"))) add(Text("enabled"), [=] { Toggle(&c->session()); });
			if (matches(Text("deleted"))) add(Text("deleted"), [=] { OpenArchive(c); });
			if (matches(Text("stream_mode"))) add(Text("stream_mode"), [] { ToggleStream(); });
			if (matches(Text("chat_drafts"))) add(Text("chat_drafts"), [=] { Drafts(c); });
			for (const auto &entry : entries) {
				const auto key = entry.id.mid(10);
				if (terms.empty() || list->count() >= 16) break;
				if (!key.contains('/') && matches(entry.title + ' ' + Words(key))) {
					add(entry.title, [=] { Jump(c, key); });
				}
			}
			if (!*first) list->add(object_ptr<Ui::FlatLabel>(list, Text("ng_search_none"), st::boxLabel));
		};
		field->changes() | rpl::on_next(update, field->lifetime());
		field->submits() | rpl::on_next([=] { if (const auto run = *first) run(); }, field->lifetime());
		box->setFocusCallback([=] { field->setFocusFast(); });
		update();
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void BindDesktop(Window::SessionController *c) {
	WatchAccess(c);
	const auto widget = c->widget();
	const auto bind = [=](QKeySequence key, Fn<void()> action) {
		for (const auto existing : widget->findChildren<QShortcut*>()) if (existing->key() == key) return;
		for (const auto existing : widget->findChildren<QAction*>()) if (existing->shortcuts().contains(key)) return;
		const auto shortcut = new QShortcut(key, widget);
		shortcut->setAutoRepeat(false);
		QObject::connect(shortcut, &QShortcut::activated, widget, crl::guard(c, std::move(action)));
		c->lifetime().add([=, weak = QPointer<QShortcut>(shortcut)] { if (weak) weak->deleteLater(); });
	};
	bind(QKeySequence(Qt::CTRL | Qt::Key_K), [=] { JumpBox(c); });
	bind(QKeySequence(Qt::CTRL | Qt::ALT | Qt::SHIFT | Qt::Key_S), [] { ToggleStream(); });
	if (Streaming) Stream(true);
}

} // namespace Memo
