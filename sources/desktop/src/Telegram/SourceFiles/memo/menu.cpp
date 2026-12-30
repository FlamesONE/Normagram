#include "styles/style_menu_icons.h"
#include "memo/chats.h"
#include "memo/copy_items.h"
#include "memo/once.h"
#include "storage/storage_account.h"
#include "QtCore/QFile"
#include "QtWidgets/QFileDialog"
#include "ui/toast/toast.h"
#include "ui/widgets/fields/input_field.h"
#include "chat_helpers/message_field.h"
#include "data/data_drafts.h"
#include "data/data_changes.h"
#include "core/application.h"
#include "mainwidget.h"
#include "boxes/peer_list_controllers.h"
#include "window/window_session_controller.h"
#include "QtCore/QMimeData"
#include "ui/click_handler.h"
#include "QtCore/QBuffer"
#include "QtCore/QTimer"
#include "QtCore/QRegularExpression"
#include "QtGui/QPainter"
#include "styles/style_boxes.h"
#include "ui/text/text_utilities.h"
#include "ui/widgets/labels.h"
#include "lang/lang_instance.h"
#include "settings/settings_common.h"
#include "ui/layers/generic_box.h"
#include "ui/widgets/buttons.h"
#include "ui/wrap/vertical_layout.h"
#include "ui/vertical_list.h"
#include "styles/style_settings.h"
#include <QtCore/QLocale>
#include "memo/rules.h"
#include "memo/strings.h"
#include "memo/ghost.h"
#include "memo/menu.h"

#include "boxes/abstract_box.h"
#include "data/data_file_click_handler.h"
#include "data/data_document.h"
#include <QtGui/QClipboard>
#include <QtGui/QGuiApplication>
#include "core/file_utilities.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_session.h"
#include "memo/media.h"
#include "memo/timeline.h"
#include "ui/boxes/confirm_box.h"
#include "ui/widgets/popup_menu.h"

#include <QtCore/QFileInfo>
#include <QtCore/QJsonObject>

#include "memo/notes_ui.h"
#include "memo/message_actions.h"
#include "memo/message_tools.h"

namespace Memo {
namespace {

QString Elapsed(qint64 seconds) {
	auto parts = QStringList();
	for (const auto &[unit, label] : { std::pair{ 86400, "elapsed_d" },
			{ 3600, "elapsed_h" }, { 60, "elapsed_m" }, { 1, "elapsed_s" } }) {
		if (seconds >= unit || (unit == 1 && parts.empty())) {
			parts.push_back(QString::number(seconds / unit) + Text(label));
			seconds %= unit;
		}
	}
	return parts.join(' ');
}

QString FileSize(qint64 bytes) {
	const auto locale = QLocale(Lang::GetInstance().id());
	auto amount = double(bytes);
	for (const auto unit : { "unit_bytes", "unit_kb", "unit_mb", "unit_gb" }) {
		if (amount < 1024. || std::string_view(unit) == "unit_gb") {
			return locale.toString(amount, 'f', bytes < 1024 ? 0 : 2) + ' ' + Text(unit);
		}
		amount /= 1024.;
	}
	return {};
}

QString Stamp(qint64 time) {
	return QDateTime::fromSecsSinceEpoch(time).toString(u"dd.MM.yyyy HH:mm:ss"_q);
}

QString FieldId(PeerId id) {
	const auto bare = qint64(id.value & PeerId::kChatTypeMask);
	return QString::number(peerIsChannel(id) ? -1000000000000LL - bare
		: peerIsChat(id) ? -bare : bare);
}

QStringList Words(const QString &text) {
	static const auto split = QRegularExpression(
		uR"([\p{L}\p{M}\p{N}_]+|\s+|[^\s])"_q);
	auto result = QStringList();
	auto it = split.globalMatch(text);
	while (it.hasNext()) result.push_back(it.next().captured());
	return result;
}

TextWithEntities ChangesBetween(const QString &old, const QString &current) {
	const auto a = Words(old);
	const auto b = Words(current);
	const auto n = int(a.size());
	const auto m = int(b.size());
	auto result = TextWithEntities();
	if (qint64(n + 1) * (m + 1) > 1500000) {
		result.append(Ui::Text::StrikeOut(old)).append('\n').append(Ui::Text::Bold(current));
		return result;
	}
	auto lengths = std::vector<uint16>((n + 1) * (m + 1));
	const auto at = [&](int i, int j) -> uint16& { return lengths[i * (m + 1) + j]; };
	for (auto i = n - 1; i >= 0; --i) {
		for (auto j = m - 1; j >= 0; --j) {
			at(i, j) = a[i] == b[j]
				? 1 + at(i + 1, j + 1)
				: std::max(at(i + 1, j), at(i, j + 1));
		}
	}
	auto i = 0, j = 0;
	while (i < n || j < m) {
		if (i < n && j < m && a[i] == b[j]) {
			result.append(a[i++]);
			++j;
			continue;
		}
		auto removed = QString(), added = QString();
		while ((i < n || j < m) && !(i < n && j < m && a[i] == b[j])) {
			if (j == m || (i < n && at(i + 1, j) >= at(i, j + 1))) removed += a[i++];
			else added += b[j++];
		}
		if (!removed.isEmpty()) result.append(Ui::Text::StrikeOut(removed));
		if (!removed.isEmpty() && !added.isEmpty()) result.append(' ');
		if (!added.isEmpty()) result.append(Ui::Text::Colorized(Ui::Text::Bold(added)));
	}
	return result;
}

struct Version {
	qint64 date = 0;
	QJsonObject data;
	QString path;
};

void VersionPreview(not_null<Ui::VerticalLayout*> list, const Version &version) {
	const auto &data = version.data;
	const auto name = data.value(u"filename"_q).toString(
		data.value(u"photo"_q).toBool() ? u"photo.jpg"_q : QString());
	const auto bytes = QByteArray::fromBase64(data.value(u"thumbnail"_q).toString().toLatin1());
	const auto image = QImage::fromData(bytes, "JPEG");
	if (!image.isNull()) {
		const auto height = style::ConvertScale(68);
		const auto preview = list->add(object_ptr<Ui::RpWidget>(list), st::boxRowPadding);
		preview->resize(1, height);
		preview->paintRequest() | rpl::on_next([=] {
			auto painter = QPainter(preview);
			painter.setRenderHint(QPainter::SmoothPixmapTransform);
			const auto size = image.size().scaled(preview->size(), Qt::KeepAspectRatio);
			painter.drawImage(QRect(QPoint(), size), image);
		}, preview->lifetime());
	}
	if (name.isEmpty()) return;
	if (!version.path.isEmpty() && QFileInfo::exists(version.path)) {
		::Settings::AddButtonWithIcon(list, rpl::single(name), st::settingsButtonNoIcon)
			->addClickHandler([path = version.path] { File::ShowInFolder(path); });
	} else {
		::Settings::AddButtonWithIcon(list, rpl::single(name), st::settingsButtonNoIcon)
			->addClickHandler([=] { QGuiApplication::clipboard()->setText(name); });
	}
}

struct VersionsView {
	std::vector<Version> rows;
	std::set<int> expanded;
	bool changes = true;
	bool missing = false;
};

void RenderVersions(not_null<Ui::VerticalLayout*> list, VersionsView *state) {
	list->clear();
	const auto &rows = state->rows;
	for (auto i = 0; i < int(rows.size()); ++i) {
		const auto &entry = rows[i];
		const auto value = entry.data.value(u"text"_q).toString();
		const auto next = i + 1 < int(rows.size()) ? &rows[i + 1] : nullptr;
		auto title = (i ? QString() : Text("current_version") + u" · "_q) + Stamp(entry.date);
		Ui::AddSubsectionTitle(list, rpl::single(std::move(title)));
		VersionPreview(list, entry);
		const auto text = state->changes && next
			? ChangesBetween(next->data.value(u"text"_q).toString(), value)
			: TextWithEntities{ value };
		if (!text.text.isEmpty()) {
			const auto label = list->add(object_ptr<Ui::FlatLabel>(list, st::boxLabel), st::boxRowPadding);
			label->setMarkedText(text);
			label->setSelectable(true);
		}
		const auto path = entry.path;
		const auto file = !path.isEmpty() && QFileInfo::exists(path);
		const auto name = entry.data.value(u"filename"_q).toString();
		if (!value.isEmpty() || file || !name.isEmpty()) {
			const auto action = "copy_version";
			::Settings::AddButtonWithIcon(list, Phrase(action), st::settingsButtonNoIcon)
				->addClickHandler([=] {
					const auto content = new QMimeData();
					if (file) content->setUrls({ QUrl::fromLocalFile(path) });
					if (!value.isEmpty() || !file) content->setText(value.isEmpty() ? name : value);
					QGuiApplication::clipboard()->setMimeData(content);
				});
		}
		auto end = i;
		while (end + 1 < int(rows.size()) && rows[end + 1].date <= entry.date
			&& entry.date - rows[end + 1].date <= 60) ++end;
		if (end > i && !state->expanded.contains(i)) {
			::Settings::AddButtonWithIcon(list,
				rpl::single(Text("rapid_edits").arg(end - i)), st::settingsButtonNoIcon)
				->addClickHandler([=] {
					QTimer::singleShot(0, list, [=] {
						for (auto j = i; j <= end; ++j) state->expanded.insert(j);
						RenderVersions(list, state);
					});
				});
			i = end;
		}
	}
	if (state->missing) {
		list->add(object_ptr<Ui::FlatLabel>(list, Phrase("missing_edits"), st::boxLabel), st::boxRowPadding);
	}
}

void RemoveWithUndo(Window::SessionController *controller, Key key, FullMsgId local) {
	const auto session = &controller->session();
	const auto rows = Database().page(key, key.message);
	if (rows.empty() || !Database().restore(key)) {
		controller->showToast(Text("remove_error"));
		return;
	}
	if (const auto item = session->data().message(local)) {
		session->data().notifyItemsAboutToBeDestroyed({ item });
		item->destroy();
	}
	const auto done = std::make_shared<bool>(false);
	const auto toast = std::make_shared<base::weak_ptr<Ui::Toast::Instance>>();
	auto content = TextWithEntities{ Text("arc_removed_toast") + ' ' };
	content.append(Ui::Text::Link(Text("arc_undo")));
	*toast = controller->showToast({
		.text = std::move(content),
		.filter = [=, weak = base::make_weak(session)](const auto &...) {
			if (*done || !weak) return false;
			if (!Database().deleted(rows.front())) return false;
			*done = true;
			if (const auto strong = toast->get()) strong->hideAnimated();
			Refresh(session->data().history(local.peer), MsgId(key.message));
			return false;
		},
		.duration = 5000,
	});
	QTimer::singleShot(5000, [=] {
		if (*done) return;
		*done = true;
		if (Database().page(key, key.message).empty() && Database().cached(key, key.message).empty()
			&& Database().remove(key)) EraseMedia(key, true);
	});
}

void PutDraft(not_null<Data::Thread*> thread, QString text, bool quote) {
	const auto history = thread->owningHistory();
	const auto root = thread->topicRootId();
	const auto sub = thread->monoforumPeerId();
	auto added = TextWithTags{ text, {} };
	if (quote) {
		added.tags.push_back({ 0, int(text.size()), Ui::InputField::kTagBlockquote });
		added.text += '\n';
	}
	Core::App().materializeLocalDrafts();
	const auto append = [=] {
		auto existing = history->localDraft(root, sub);
		if (!existing) {
			auto draft = std::make_unique<Data::Draft>();
			draft->reply.topicRootId = root;
			draft->reply.monoforumPeerId = sub;
			existing = draft.get();
			history->setLocalDraft(std::move(draft));
		}
		existing->textWithTags = JoinDraftTexts(existing->textWithTags, added);
		const auto end = int(existing->textWithTags.text.size());
		existing->cursor = MessageCursor{ end, end, Ui::kQFixedMax };
		existing->aiApplied = false;
	};
	append();
	history->session().changes().localDraftAdded(thread, append);
}

} // namespace

void ShowVersions(HistoryItem *item) {
	const auto id = Original(item);
	ShowVersions(Identity(item->history(), id ? id : item->id), id ? nullptr : item);
}

void ShowVersions(Key key, HistoryItem *live) {
	const auto previous = Database().versions(key);
	if (previous.empty()) return;
	auto rows = std::vector<Version>();
	auto sent = previous.front().date;
	auto current = QJsonObject();
	if (live) {
		current = Snapshot(live);
		sent = live->date();
	} else {
		auto stored = Database().page(key, key.message);
		if (stored.empty()) stored = Database().cached(key, key.message);
		if (!stored.empty()) {
			current = Decode(stored.front());
			sent = stored.front().date;
		}
	}
	if (!current.isEmpty()) {
		const auto edited = current.value(u"edited"_q).toInteger();
		rows.push_back({ edited > 0 ? edited : sent, current, live ? QString() : MediaPath(key) });
	}
	for (auto i = previous.rbegin(); i != previous.rend(); ++i) {
		auto data = Decode(*i);
		const auto path = EditPath(key, data.value(u"editFile"_q).toString());
		rows.push_back({ i->date, std::move(data), path });
	}
	Ui::show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("versions"));
		const auto state = box->lifetime().make_state<VersionsView>();
		state->rows = rows;
		state->missing = rows.back().date > sent;
		const auto list = box->verticalLayout();
		RenderVersions(list, state);
		const auto mode = box->lifetime().make_state<rpl::variable<QString>>(Text("full_version"));
		box->addLeftButton(mode->value(), [=] {
			state->changes = !state->changes;
			*mode = Text(state->changes ? "full_version" : "show_changes");
			RenderVersions(list, state);
		});
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

ClickHandlerPtr VersionsLink(HistoryItem *item) {
	const auto id = Original(item);
	if (!id && !item->isRegular()) return nullptr;
	const auto key = Identity(item->history(), id ? id : item->id);
	if (!Database().versionCount(key)) return nullptr;
	const auto full = item->fullId();
	const auto session = &item->history()->session();
	return std::make_shared<LambdaClickHandler>(crl::guard(session, [=] {
		if (const auto current = session->data().message(full)) ShowVersions(current);
	}));
}

QString DeletionTooltip(const QJsonObject &data, qint64 sent) {
	const auto how = data.value(u"deletedHow"_q).toString();
	const auto at = data.value(u"deletedAt"_q).toInteger();
	const auto after = data.value(u"deletedAfter"_q).toInteger();
	if (at < sent || !at) {
		return Text("deleted_unknown");
	}
	const auto locale = QLocale(Lang::GetInstance().id());
	const auto end = QDateTime::fromSecsSinceEpoch(at);
	const auto format = [&](QDateTime value) {
		return locale.toString(value, value.date().year() == QDate::currentDate().year()
			? Text("short_stamp") : Text("long_stamp"));
	};
	if (how == u"live") {
		return Text("deleted_live").arg(format(end), Elapsed(at - sent));
	} else if (how == u"found" && after >= sent && after <= at) {
		const auto start = QDateTime::fromSecsSinceEpoch(after);
		const auto same = start.date() == end.date();
		return Text("deleted_between").arg(
			same ? start.toString(u"HH:mm:ss"_q) : format(start),
			same ? end.toString(u"HH:mm:ss"_q) : format(end));
	}
	return Text("deleted_unknown");
}

void ShowDetails(HistoryItem *item) {
	const auto id = Original(item);
	const auto key = Identity(item->history(), id ? id : item->id);
	const auto sent = item->date();
	auto data = QJsonObject();
	const auto retained = Once::Retained(item);
	if (id) {
		const auto db = retained ? Once::Records() : &Database();
		if (!db) return;
		const auto rows = db->page(key, key.message);
		if (rows.empty()) {
			return;
		}
		data = Decode(rows.front());
	} else {
		data = Snapshot(item);
	}
	const auto peer = FieldId(item->history()->peer->id);
	const auto from = data.value(u"author"_q).toString().toULongLong();
	const auto author = from ? FieldId(PeerId(from)) : QString();
	Ui::show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("details"));
		const auto list = box->verticalLayout();
		static const auto rowStyle = [] {
			auto result = st::settingsButtonNoIcon;
			result.rightLabel.textFg = st::windowFg;
			return result;
		}();
		auto lines = QStringList();
		const auto group = [&](const char *name) {
			Ui::AddSubsectionTitle(list, Phrase(name));
			if (!lines.empty()) lines.push_back(QString());
			lines.push_back(Text(name));
		};
		const auto field = [&](const char *name, QString value) {
			if (value.isEmpty()) return;
			const auto title = Text(name);
			lines.push_back(title + u" · "_q + value);
			const auto button = ::Settings::AddButtonWithLabel(
				list, rpl::single(title), rpl::single(value), rowStyle);
			button->setToolTip(Text("copy_value"));
			button->addClickHandler([=] { QGuiApplication::clipboard()->setText(value); });
		};
		group("info_time");
		field("info_sent", Stamp(sent));
		if (const auto edit = data.value(u"edited"_q).toInt()) field("info_edit", Stamp(edit));
		if (const auto fwd = data.value(u"forwardDate"_q).toInt()) field("info_forward", Stamp(fwd));
		if (retained) {
			const auto expired = data.value(u"expiredAt"_q).toInteger();
			field("once_gone", expired ? Stamp(expired) : Text("time_unknown"));
		} else if (id) {
			const auto at = data.value(u"deletedAt"_q).toInteger();
			const auto after = data.value(u"deletedAfter"_q).toInteger();
			const auto how = data.value(u"deletedHow"_q).toString();
			if (at >= sent && how == u"live") {
				field("label", Stamp(at));
				field("info_lifetime", Elapsed(at - sent));
			} else if (at >= after && after >= sent && how == u"found") {
				field("info_seen", Stamp(after));
				field("info_found", Stamp(at));
				field("info_lifetime", Elapsed(after - sent) + u" – "_q + Elapsed(at - sent));
			} else {
				field("label", Text("time_unknown"));
			}
			if (data.value(u"deletedByMe"_q).toBool()) field("info_by", Text("info_you"));
			if (!data.value(u"out"_q).toBool()) {
				const auto read = data.value(u"readByMe"_q);
				field("info_read", Text(!read.isBool() ? "info_unknown"
					: read.toBool() ? "info_yes" : "info_no"));
			}
		}
		group("info_author");
		field("info_name", data.value(u"name"_q).toString());
		field("info_author_id", author);
		field("info_original", data.value(u"forwardName"_q).toString());
		if (data.contains(u"bytes"_q) || data.contains(u"filename"_q)) {
			group("info_file");
			field("info_filename", data.value(u"filename"_q).toString());
			const auto bytes = data.value(u"bytes"_q).toString().toLongLong();
			if (bytes > 0) field("info_size", FileSize(bytes));
			field("info_mime", data.value(u"mime"_q).toString());
			const auto width = data.value(u"width"_q).toInt();
			const auto height = data.value(u"height"_q).toInt();
			if (width > 0 && height > 0) {
				field("info_dimensions", QString::number(width) + u" × "_q + QString::number(height));
			}
			if (id && !retained) {
				const auto path = MediaPath(key);
				if (QFileInfo::exists(path)) field("info_path", path);
				else field("info_status", Text("file_missing"));
			}
		}
		group("info_tech");
		field("info_id", QString::number(key.message));
		field("info_peer", peer);
		if (data.value(u"views"_q).toInt() > 0) field("info_views", QString::number(data.value(u"views"_q).toInt()));
		box->addLeftButton(Phrase("info_copy"), [=] {
			QGuiApplication::clipboard()->setText(lines.join('\n'));
		});
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

void ForwardCopy(Ui::PopupMenu *menu, Window::SessionController *controller,
		Main::Session *session, QString text, QString path) {
	const auto exists = !path.isEmpty() && QFileInfo::exists(path);
	if (!text.isEmpty() || exists) {
		menu->addAction(Text("arc_forward"), crl::guard(controller, [=] {
			const auto box = std::make_shared<base::weak_qptr<Ui::BoxContent>>();
			const auto choose = [=](not_null<Data::Thread*> thread) {
				if (const auto strong = box->get()) strong->closeBox();
				controller->showThread(thread);
				if (!text.isEmpty()) PutDraft(thread, text, false);
				if (exists) controller->content()->sendPaths(thread, { path });
			};
			*box = controller->show(Box<PeerListBox>(
				std::make_unique<ChooseRecipientBoxController>(session, choose), [](not_null<PeerListBox*> box) { box->addButton(tr::lng_cancel(), [=] { box->closeBox(); }); }));
		}), &st::menuIconForward);
	}
}

bool ExclusiveMenu(HistoryItem *item) {
	return item && (Original(item) || LookupCopy(item) || Once::Retained(item) || ProtectedSource(item));
}

void ShowComments(Key key, int offset = 0) {
	const auto rows = Database().comments(key, offset);
	if (rows.empty()) return;
	Ui::show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("saved_comments"));
		const auto list = box->verticalLayout();
		for (int i = 0; i < std::min(40, int(rows.size())); ++i) {
			const auto data = Decode(rows[i]);
			Ui::AddSubsectionTitle(list, rpl::single(data.value(u"name"_q).toString() + u" · "_q + Stamp(rows[i].date)));
			const auto label = list->add(object_ptr<Ui::FlatLabel>(list, st::boxLabel), st::boxRowPadding);
			label->setMarkedText(TextWithEntities{ data.value(u"text"_q).toString() });
		}
		if (offset) box->addLeftButton(rpl::single(u"←"_q), [=] { box->closeBox(); ShowComments(key, offset - 40); });
		if (rows.size() > 40) box->addButton(rpl::single(u"→"_q), [=] { box->closeBox(); ShowComments(key, offset + 40); });
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

bool AddActions(Ui::PopupMenu *menu, HistoryItem *item, Window::SessionController *controller) {
	if (ProtectedSource(item)) {
		menu->addAction(Text("chat_locked"), [] {}, &st::menuIconLock);
		return true;
	}
	if (!item) {
		return false;
	}
	if (const auto copy = LookupCopy(item)) {
		if (!item->forbidsSaving() && item->history()->peer->allowsForwarding()) {
			if (!copy->text.isEmpty()) {
				menu->addAction(Text("arc_copy"), [text = copy->text] {
					QGuiApplication::clipboard()->setText(text);
				}, &st::menuIconCopy);
			}
			ForwardCopy(menu, controller, &item->history()->session(), copy->text, copy->path);
		}
		return true;
	}
	const auto id = Original(item);
	if (!id && !item->isRegular()) {
		return false;
	}
	const auto key = Identity(item->history(), id ? id : item->id);
	if (Once::Retained(item)) {
		const auto session = &item->history()->session();
		const auto local = item->fullId();
		menu->addAction(Text("details"), crl::guard(session, [=] {
			if (const auto current = session->data().message(local)) ShowDetails(current);
		}), &st::menuIconInfo);
		menu->addAction(Text("arc_forget"), crl::guard(session, [=] {
			Once::Remove(key);
			if (const auto current = session->data().message(local)) {
				session->data().notifyItemsAboutToBeDestroyed({ current });
				current->destroy();
			}
			if (const auto live = session->data().message(local.peer, MsgId(key.message))) {
				session->data().requestItemResize(live);
			}
		}), &st::menuIconDelete);
		return true;
	}
	if (id && !Database().comments(key).empty()) {
		menu->addAction(Text("saved_comments"), crl::guard(controller, [=] { ShowComments(key); }), &st::menuIconInfo);
	}
	if (!id) Actions(menu, item, controller, key);
	if (CanCapture(item)) {
		const auto full = item->fullId();
		SnapshotAction(menu, controller, { full });
		if (!id && !item->originalText().text.isEmpty()) {
			const auto used = item->translation() && item->translation()->used;
			menu->addAction(Text(used ? "original_text" : "inline_translate"), crl::guard(controller, [=] {
				if (const auto current = controller->session().data().message(full)) {
					if (used) (void)current->translationShowRequiresRequest({});
					else TranslateInline(controller, current);
				}
			}), &st::menuIconTranslate);
		}
		if (const auto path = SavedFile(item); !path.isEmpty()) {
			menu->addAction(Text("quick_look"), crl::guard(controller, [=] {
				QuickLook(SavedFile(controller->session().data().message(full)));
			}), &st::menuIconExpand);
		}
	}
	const auto fullId = item->fullId();
	if (id) menu->addAction(Text("msg_note"), crl::guard(controller, [=] { EditNote(controller, key, fullId); }), &st::menuIconEdit);
	if (id) menu->addAction(Text("msg_remind"), crl::guard(controller, [=] { Remind(controller, key); }), &st::menuIconSchedule);
	if (const auto count = Database().versionCount(key)) {
		const auto session = &item->history()->session();
		const auto full = item->fullId();
		menu->addAction(Text("versions") + u" (%1)"_q.arg(count), crl::guard(session, [=] {
			if (const auto current = session->data().message(full)) ShowVersions(current);
		}), &st::menuIconGroupLog);
	}
	if (!id) {
		const auto session = &item->history()->session();
		if (HideRead(session, item->history()->peer)) {
			const auto full = item->fullId();
			menu->addAction(Text("g_until"), crl::guard(session, [=] {
				if (const auto live = session->data().message(full)) {
					ReadServer(live->history(), live->id, live->topicRootId());
				}
			}), &st::menuIconTimer);
		}
		return false;
	}
	const auto session = &item->history()->session();
	const auto local = item->fullId();
	const auto rows = Database().page(key, key.message);
	if (rows.empty()) return true;
	const auto data = Decode(rows.front());
	const auto text = data.value(u"text"_q).toString();
	const auto path = MediaPath(key);
	const auto exists = QFileInfo::exists(path);
	const auto topic = Topic(item);
	const auto sub = item->sublistPeerId();
	const auto quote = text.isEmpty() ? data.value(u"filename"_q).toString() : text;
	if (!quote.isEmpty()) {
		menu->addAction(Text("arc_quote"), crl::guard(controller, [=] {
			const auto history = session->data().history(local.peer);
			if (const auto thread = history->threadFor(topic, sub)) PutDraft(thread, quote, true);
		}), &st::menuIconReply);
		menu->addAction(Text("arc_copy"), [=] { QGuiApplication::clipboard()->setText(quote); }, &st::menuIconCopy);
	}
	ForwardCopy(menu, controller, session, text, path);
	if (exists) {
		const auto name = QFileInfo(data.value(u"filename"_q).toString()).fileName();
		menu->addAction(Text("save_as"), crl::guard(controller, [=] {
			const auto target = QFileDialog::getSaveFileName(nullptr, Text("save_as"), name);
			if (target.isEmpty()) return;
			const auto weak = base::make_weak(controller);
			crl::async([=] {
				const auto ok = QFile::copy(path, target);
				crl::on_main(weak, [=] { controller->showToast(Text(ok ? "done" : "failed")); });
			});
		}), &st::menuIconDownload);
	}
	menu->addAction(Text("details"), crl::guard(session, [=] {
		if (const auto current = session->data().message(local)) ShowDetails(current);
	}), &st::menuIconInfo);
	menu->addAction(Text("arc_forget"), crl::guard(controller, [=] {
		RemoveWithUndo(controller, key, local);
	}), &st::menuIconDelete);
	return true;
}

} // namespace Memo
