#pragma once

#include "styles/style_menu_icons.h"
#include "memo/chats.h"
#include "ui/widgets/fields/input_field.h"
#include "ui/widgets/discrete_sliders.h"
#include "base/random.h"
#include "dialogs/dialogs_row.h"
#include "dialogs/ui/dialogs_layout.h"
#include "styles/style_dialogs.h"
#include "ui/abstract_button.h"
#include "data/data_messages.h"
#include "data/data_peer_values.h"
#include "history/view/history_view_element.h"
#include "history/view/history_view_list_widget.h"
#include "info/info_top_bar.h"
#include "info/info_wrap_widget.h"
#include "lang/lang_instance.h"
#include "memo/copy_items.h"
#include "ui/boxes/calendar_box.h"
#include "ui/chat/chat_style.h"
#include "ui/search_field_controller.h"
#include "ui/ui_utility.h"
#include "ui/widgets/elastic_scroll.h"
#include "window/section_memento.h"
#include "window/section_widget.h"
#include "styles/style_chat.h"
#include "styles/style_chat_helpers.h"
#include "styles/style_window.h"
#include <QtWidgets/QFileDialog>
#include <QtGui/QShortcut>

namespace Memo::Copies {
namespace {

QString Date(Id stamp) {
	return QLocale().toString(QDateTime::fromSecsSinceEpoch(stamp), QLocale::ShortFormat);
}

QString LocalFile(const Chat &chat, const QJsonObject &data) {
	const auto name = data.value(u"file"_q).toString();
	if (chat.restricted || name.isEmpty() || name.contains('/') || name.startsWith('.')) return {};
	const auto path = Folder(chat) + name;
	return QFileInfo(path).isFile() && !QFileInfo(path).isSymLink() ? path : QString();
}

QString Body(QJsonObject o) {
	auto lines = QStringList();
	const auto add = [&](QString s) { if (!s.isEmpty()) lines.push_back(s); };
	add(o.value(u"forwardName"_q).toString());
	add(o.value(u"quote"_q).toString());
	add(o.value(u"text"_q).toString());
	add(o.value(u"note"_q).toString());
	add(o.value(u"preview"_q).toString());
	add(o.value(u"filename"_q).toString());
	if (lines.empty()) add(o.value(u"kind"_q).toString());
	auto reactions = QStringList();
	for (const auto r : o.value(u"reactions"_q).toArray()) {
		const auto obj = r.toObject();
		reactions.push_back(obj.value(u"emoji"_q).toString() + ' ' + QString::number(obj.value(u"count"_q).toInt()));
	}
	add(reactions.join(u"   "_q));
	return lines.join('\n');
}

bool Export(const Chat &c, const std::vector<Record> &rows, const QString &path, bool html) {
	if (path.isEmpty() || c.restricted) return false;
	auto output = QSaveFile(path);
	if (!output.open(QIODevice::WriteOnly)) return false;
	const auto put = [&](const QByteArray &bytes) { return output.write(bytes) == bytes.size(); };
	if (!put(html ? QByteArray("<!doctype html><meta charset=utf-8><style>body{max-width:720px;margin:auto;font:16px system-ui}article{white-space:pre-wrap;padding:16px;border-bottom:1px solid #aaa}</style><h1>")
		+ QString::fromStdString(c.title).toHtmlEscaped().toUtf8() + "</h1>" : QByteArray("["))) return false;
	auto first = true;
	for (const auto &r : rows) {
		auto data = Decode(r);
		data.remove(u"native"_q);
		data.remove(u"native_layer"_q);
		data.insert(u"mid"_q, QString::number(r.key.message));
		data.insert(u"stamp"_q, qint64(r.date));
		data.insert(u"peer"_q, QString::number(c.peer));
		auto link = QString();
		auto versions = data.value(u"versions"_q).toArray();
		for (auto i = 0; i < versions.size(); ++i) {
			auto old = versions.at(i).toObject();
			old.remove(u"native"_q);
			old.remove(u"native_layer"_q);
			versions[i] = old;
			const auto file = LocalFile(c, old);
			if (file.isEmpty()) continue;
			const auto dir = path + u".files"_q;
			const auto name = QString::number(r.key.message) + u"-edit-%1.bin"_q.arg(i);
			if (!QDir().mkpath(dir) || !QFile::copy(file, dir + '/' + name)) return false;
			old.insert(u"file"_q, QFileInfo(dir).fileName() + '/' + name);
			versions[i] = old;
		}
		data.insert(u"versions"_q, versions);
		const auto source = LocalFile(c, data);
		if (!source.isEmpty()) {
			const auto dir = path + u".files"_q;
			const auto name = QString::number(r.key.message) + u".bin"_q;
			if (!QDir().mkpath(dir) || !QFile::copy(source, dir + '/' + name)) return false;
			const auto file = QFileInfo(dir).fileName() + '/' + name;
			data.insert(u"file"_q, file);
			link = u"<br><a download href=\"%1\">%2</a>"_q.arg(file.toHtmlEscaped(), Text("info_file").toHtmlEscaped());
		}
		if (html) {
			if (!put(u"<article><b>%1 · %2</b>\n%3%4</article>"_q.arg(
					data.value(u"name"_q).toString().toHtmlEscaped(), Date(r.date).toHtmlEscaped(),
					Body(data).toHtmlEscaped(), link).toUtf8())) return false;
		} else if ((!first && !put(",")) || !put(QJsonDocument(data).toJson(QJsonDocument::Compact))) return false;
		first = false;
	}
	return (html || put("]")) && output.commit();
}

using Rows = std::shared_ptr<std::vector<Record>>;
using Controller = Window::SessionController;

QString Day(Id stamp) {
	const auto locale = QLocale(Lang::GetInstance().id().startsWith(u"ru") ? QLocale::Russian : QLocale::English);
	const auto date = QDateTime::fromSecsSinceEpoch(stamp).date();
	return locale.toString(date, date.year() == QDate::currentDate().year() ? u"d MMMM"_q : u"d MMMM yyyy"_q);
}

void Load(Chat c, Fn<void(Rows, qint64)> done) {
	const auto path = (Directory() + u"memo.db"_q).toStdString();
	const auto folder = Folder(c);
	crl::async([=] {
		sqlite3 *db = nullptr;
		auto rows = std::make_shared<std::vector<Record>>();
		auto bytes = qint64(0);
		const auto ok = sqlite3_open_v2(path.c_str(), &db, SQLITE_OPEN_READONLY, nullptr) == SQLITE_OK
			&& Repository(db).each(c, [&](const Record &r) {
				bytes += r.payload.size();
				const auto add = [&](const QJsonObject &data) {
					const auto name = data.value(u"file"_q).toString();
					if (!name.isEmpty() && !name.contains('/') && !name.startsWith('.')) bytes += QFileInfo(folder + name).size();
				};
				const auto data = Decode(r);
				add(data);
				for (const auto version : data.value(u"versions"_q).toArray()) add(version.toObject());
				rows->push_back(r);
				return true;
			});
		sqlite3_close(db);
		crl::on_main([=] { done(ok ? rows : nullptr, bytes); });
	});
}

void SaveAs(Controller *controller, QWidget *box, Chat c, Rows rows, bool html) {
	if (c.restricted) return;
	const auto peer = controller->session().data().peerLoaded(Internal(c.peer));
	if (Locked(peer) || (peer && !peer->allowsForwarding())) return;
	const auto path = QFileDialog::getSaveFileName(box, Text("arc_export"), html ? u"chat.html"_q : u"chat.json"_q);
	if (path.isEmpty() || Locked(peer)) return;
	const auto guard = base::make_weak(controller);
	crl::async([=] {
		const auto success = Export(c, *rows, path, html);
		crl::on_main([=] { if (guard) guard->showToast(Text(success ? "done" : "failed")); });
	});
}

QJsonObject Unpack(const Chat &chat, const Record &row) {
	auto data = Decode(row);
	const auto native = data.value(u"native"_q).toObject();
	if (!chat.restricted && data.value(u"native_layer"_q).toInt() == 1 && !native.isEmpty()) {
		return native;
	}
	const auto author = data.value(u"author"_q).toString().toLongLong();
	if (author) data.insert(u"author"_q, QString::number(Internal(author).value));
	data.insert(u"album"_q, data.value(u"group"_q));
	auto entities = QJsonArray();
	for (const auto entry : data.value(u"entities"_q).toArray()) {
		const auto o = entry.toObject();
		const auto type = o.value(u"type"_q).toString();
		for (auto i = 1; i < int(EntityNames.size()); ++i) {
			if (type == QLatin1String(EntityNames[i])) {
				entities.append(QJsonArray{ i, o.value(u"offset"_q), o.value(u"length"_q), o.value(u"data"_q) });
				break;
			}
		}
	}
	data.insert(u"entities"_q, entities);
	return data;
}

struct Archive {
	Chat chat;
	Rows rows;
	qint64 bytes;
};

using namespace HistoryView;

class Section final : public Window::SectionWidget, private WindowListDelegate {
public:
	Section(QWidget *parent, not_null<Controller*> window, Archive archive)
	: SectionWidget(parent, window)
	, WindowListDelegate(window)
	, _archive(std::move(archive))
	, _history(window->session().data().history(Internal(_archive.chat.peer)))
	, _bar(this, window, st::infoTopBar, Info::SelectedItems{})
	, _tabs(this, st::dialogsSearchTabs)
	, _scroll(std::make_unique<Ui::ElasticScroll>(
		this, window->chatStyle()->value(lifetime(), st::historyScroll)))
	, _button(this, Text("cc_stamp").arg(Day(_archive.chat.stamp)), st::historyComposeButton) {
		Window::ChatThemeValueFromPeer(window, _history->peer
		) | rpl::on_next([=](std::shared_ptr<Ui::ChatTheme> theme) {
			_theme = std::move(theme);
			window->setChatStyleTheme(_theme);
		}, lifetime());

		_bar.enableBackButton();
		_bar.backRequest() | rpl::on_next([=] { window->showBackFromStack(); }, lifetime());
		const auto menu = _bar.addButton(base::make_unique_q<Ui::IconButton>(&_bar, st::infoTopBarMenu));
		menu->setClickedCallback([=] { showMenu(menu); });
		_tabs.setSections(std::vector<QString>{ Text("cc_tab_all"), Text("arc_photo"),
			Text("arc_video"), Text("cc_audio"), Text("arc_file") });
		_tabs.hide();
		_tabs.sectionActivated() | rpl::on_next([=](int index) {
			_category = index;
			filter(_search.query().trimmed());
		}, lifetime());
		const auto header = Ui::CreateChild<Ui::AbstractButton>(&_bar);
		header->setPointerCursor(true);
		header->setClickedCallback([=] { details(); });
		const auto &style = st::infoTopBar;
		const auto title = Ui::CreateChild<Ui::FlatLabel>(header,
			QString::fromStdString(_archive.chat.title), style.titleWithSubtitle);
		const auto subtitle = Ui::CreateChild<Ui::FlatLabel>(header, Text("cc_subtitle"), style.subtitle);
		title->setAttribute(Qt::WA_TransparentForMouseEvents);
		subtitle->setAttribute(Qt::WA_TransparentForMouseEvents);
		const auto side = style::ConvertScale(36);
		const auto avatar = header->lifetime().make_state<Ui::PeerUserpicView>();
		header->paintRequest() | rpl::on_next([=] {
			auto painter = QPainter(header);
			_history->peer->paintUserpic(painter, *avatar, 0, (header->height() - side) / 2, side);
		}, header->lifetime());
		_bar.sizeValue() | rpl::on_next([=](QSize size) {
			const auto &stBar = st::infoTopBar;
			const auto x = stBar.back.width;
			const auto left = side + style::ConvertScale(10);
			const auto right = st::infoTopBarMenu.width + st::infoTopBarSearch.width;
			header->setGeometry(x, 0, std::max(1, size.width() - x - right), size.height());
			title->resizeToWidth(std::max(1, header->width() - left));
			subtitle->resizeToWidth(std::max(1, header->width() - left));
			title->move(left, stBar.titleWithSubtitlePosition.y());
			subtitle->move(left, stBar.subtitlePosition.y());
		}, header->lifetime());
		_bar.createSearchView(&_search, rpl::single(true), false);
		for (const auto child : _bar.findChildren<QWidget*>()) {
			if (const auto field = dynamic_cast<Ui::InputField*>(child)) {
				const auto wrap = static_cast<Ui::RpWidget*>(field->parentWidget());
				header->raise();
				wrap->shownValue() | rpl::on_next([=](bool shown) {
					header->setVisible(!shown);
				}, header->lifetime());
			}
		}
		_search.queryChanges() | rpl::on_next([=](QString query) { filter(query.trimmed()); }, lifetime());
		const auto find = new QShortcut(QKeySequence::Find, this);
		find->setContext(Qt::WidgetWithChildrenShortcut);
		QObject::connect(find, &QShortcut::activated, this, [=] { _bar.showSearch(); });
		_button.setClickedCallback([=] { details(); });
		_scroll->setHandleTouch(false);
		_inner = _scroll->setOwnedWidget(object_ptr<ListWidget>(
			this, &window->session(), static_cast<ListDelegate*>(this)));
		_scroll->setOverscrollBg(Qt::transparent);
		_scroll->scrolls() | rpl::on_next([=] { visible(); }, lifetime());
		_inner->scrollKeyEvents() | rpl::on_next([=](not_null<QKeyEvent*> e) {
			_scroll->keyPressEvent(e);
		}, lifetime());
		_scroll->show();
		_button.show();
		_bar.show();
	}
	~Section() {
		++*_ticket;
		_scroll.reset();
		for (const auto &[index, id] : _items) {
			if (const auto item = _history->owner().message(id)) item->destroy();
		}
	}
	void start(QRect geometry) {
		setGeometry(geometry);
		Ui::SendPendingMoveResizeEvents(this);
		reset(Data::MaxMessagePosition);
	}
	bool showInternal(not_null<Window::SectionMemento*>, const Window::SectionShow &) override {
		return false;
	}
	bool showMessage(PeerId peer, const Window::SectionShow &params, MsgId id) override {
		if (peer != _history->peer->id || !_positions.contains(id)) return false;
		_inner->showAtPosition(materialize(_positions.at(id))->position(), params);
		return true;
	}
	bool floatPlayerHandleWheelEvent(QEvent *e) override { return _scroll->viewportEvent(e); }
	QRect floatPlayerAvailableRect() override { return mapToGlobal(_scroll->geometry()); }

private:
	void reset(Data::MessagePosition position) {
		auto state = ListMemento(position);
		_inner->restoreState(&state);
	}
	void visible() {
		if (!_inner || !_scroll) return;
		const auto y = _scroll->scrollTop();
		_inner->setVisibleTopBottom(y, y + _scroll->height());
	}
	void resizeEvent(QResizeEvent *) override {
		if (!_inner) return;
		layoutChat();
	}
	void layoutChat() {
		_bar.resizeToWidth(width());
		_button.resizeToWidth(width());
		_button.move(0, height() - _button.height());
		_tabs.resizeToWidth(width());
		_tabs.move(0, _bar.height());
		const auto top = _bar.height() + (_showMedia ? _tabs.height() : 0);
		_scroll->setGeometry(0, top, width(), std::max(0, _button.y() - top));
		_inner->resizeToWidth(width(), _scroll->height());
		visible();
	}
	void paintEvent(QPaintEvent *e) override {
		if (animatingShow()) return SectionWidget::paintEvent(e);
		SectionWidget::PaintBackground(controller(), _theme.get(), this, e->rect());
		if (_showMedia) QPainter(this).fillRect(_tabs.geometry(), st::windowBg);
	}
	void doSetInnerFocus() override { _inner->setFocus(); }
	QPixmap grabForShowAnimation(const Window::SectionSlideParams &params) override {
		_tabs.setVisible(_showMedia);
		return SectionWidget::grabForShowAnimation(params);
	}
	void showFinishedHook() override {
		_tabs.setVisible(_showMedia);
		layoutChat();
		_inner->showFinished();
	}
	void checkActivation() override { _inner->checkActivation(); }

	HistoryItem *materialize(int index, bool resolve = true) {
		if (const auto it = _items.find(index); it != _items.end()) {
			if (const auto item = _history->owner().message(it->second)) return item;
		}
		const auto &rows = *_archive.rows;
		const auto &row = rows[index];
		auto data = Unpack(_archive.chat, row);
		const auto reply = data.take(u"reply"_q).toVariant().toLongLong();
		const auto peer = data.take(u"replyPeer"_q).toString().toULongLong();
		if (reply && reply < row.key.message && (!peer || peer == _history->peer->id.value)) {
			const auto i = std::lower_bound(rows.begin(), rows.end(), reply,
				[](const Record &r, Id id) { return r.key.message < id; });
			if (i != rows.end() && i->key.message == reply && (resolve || _items.contains(int(i - rows.begin())))) {
				const auto target = materialize(int(i - rows.begin()), false);
				data.insert(u"replyPeer"_q, QString::number(_history->peer->id.value));
				data.insert(u"reply"_q, qint64(target->id.bare));
			}
		}
		data.remove(u"topic"_q);
		data.insert(u"restricted"_q, _archive.chat.restricted);
		if (const auto album = data.value(u"album"_q).toString(); !album.isEmpty() && album != u"0") {
			if (!_albums.contains(album)) _albums[album] = QString::number(base::RandomValue<uint64>());
			data.insert(u"album"_q, _albums.at(album));
		}
		const auto item = MakeCopy(_history, { row.key, row.date,
			QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString() },
			LocalFile(_archive.chat, Decode(row)));
		_items[index] = item->fullId();
		_positions[item->id] = index;
		return item;
	}
	void filter(QString query) {
		const auto category = _category;
		const auto ticket = _ticket;
		const auto current = ++*ticket;
		const auto rows = _archive.rows;
		const auto guard = QPointer<Section>(this);
		crl::async([=] {
			auto matches = std::make_shared<std::vector<int>>();
			if (!query.isEmpty() || category) for (auto i = 0; i < int(rows->size()); ++i) {
				if (*ticket != current) return;
				const auto data = Decode((*rows)[i]);
				if (category) {
					const auto type = data.value(u"photo"_q).toBool() ? 1
						: (data.value(u"video"_q).toBool() || data.value(u"round"_q).toBool()) ? 2
						: (data.value(u"voice"_q).toBool() || data.value(u"mime"_q).toString().startsWith(u"audio/")) ? 3
						: data.contains(u"mediaId"_q) ? 4 : 0;
					if (category != type) continue;
				}
				if (query.isEmpty() || (data.value(u"name"_q).toString() + '\n' + Body(data)).contains(query, Qt::CaseInsensitive)) {
					matches->push_back(i);
				}
			}
			crl::on_main([=] {
				if (!guard || *ticket != current) return;
				_matches = (query.isEmpty() && !category) ? nullptr : matches;
				static constexpr auto empty = std::array{
					"cc_empty", "cc_no_photo", "cc_no_video", "cc_no_audio", "cc_no_file" };
				_button.setText(!query.isEmpty() ? Text("cc_matches").arg(matches->size())
					: category && matches->empty() ? Text(empty.at(category))
					: Text("cc_stamp").arg(Day(_archive.chat.stamp)));
				reset(Data::MaxMessagePosition);
			});
		});
	}
	void calendar() {
		const auto day = QDateTime::fromSecsSinceEpoch(_archive.chat.stamp).date();
		controller()->show(Box<Ui::CalendarBox>(Ui::CalendarBoxArgs{
			.month = day, .highlighted = day,
			.callback = crl::guard(this, [=](QDate date, Fn<void()> close) {
				close();
				_category = 0;
				_tabs.setActiveSectionFast(0);
				_search.setQuery({});
				++*_ticket;
				_matches.reset();
				_button.setText(Text("cc_stamp").arg(Day(_archive.chat.stamp)));
				const auto &rows = *_archive.rows;
				const auto i = std::lower_bound(rows.begin(), rows.end(), date.startOfDay().toSecsSinceEpoch(),
					[](const Record &r, Id t) { return r.date < t; });
				reset(i == rows.end() ? Data::MaxMessagePosition : materialize(int(i - rows.begin()))->position());
			}),
		}));
	}
	void media() {
		_showMedia = !_showMedia;
		_tabs.setVisible(_showMedia);
		layoutChat();
		_category = _tabs.isHidden() ? 0 : 1;
		_tabs.setActiveSectionFast(_category);
		filter(_search.query().trimmed());
	}
	void details() {
		controller()->show(Ui::MakeInformBox(Text("cc_stamp").arg(Day(_archive.chat.stamp))
			+ '\n' + Text("cc_count").arg(_archive.rows->size()).arg(Size(_archive.bytes))
			+ (_archive.chat.state == "ready" ? QString() : '\n' + Text("cc_partial"))));
	}
	void showMenu(QWidget *menu) {
		const auto popup = new Ui::PopupMenu(menu, st::popupMenuWithIcons);
		popup->setAttribute(Qt::WA_DeleteOnClose);
		const auto c = _archive.chat;
		const auto p = _history->peer.get();
		popup->addAction(Text("cc_details"), [=] { details(); }, &st::menuIconInfo);
		popup->addAction(Text("cc_media"), [=] { media(); }, &st::menuIconPhotoSet);
		popup->addAction(Text("cc_date"), [=] { calendar(); }, &st::menuIconSchedule);
		if (!c.restricted && p->allowsForwarding()) {
			for (const auto html : { true, false }) {
				popup->addAction(Text(html ? "cc_html" : "cc_json"), [=] {
					SaveAs(controller(), this, c, _archive.rows, html);
				}, &st::menuIconExport);
			}
		}
		if (c.state != "ready") popup->addAction(Text("cc_continue"), [=] { Begin(p); }, &st::menuIconDownload);
		popup->addAction(Text("cc_erase"), [=] {
			controller()->show(Ui::MakeConfirmBox({
				.text = Text("cc_remove").arg(QString::fromStdString(c.title), QString::number(_archive.rows->size()), Size(_archive.bytes)),
				.confirmed = crl::guard(this, [=] {
					if (Jobs.contains(p) || !Db().remove(c)) {
						controller()->showToast(Text("failed"));
						return;
					}
					const auto folder = Folder(c);
					crl::async([folder, guard = base::make_weak(controller())] {
						if (QDir(folder).exists() && !QDir(folder).removeRecursively()) {
							crl::on_main([=] { if (guard) guard->showToast(Text("failed")); });
						}
					});
					controller()->showBackFromStack();
				}),
				.confirmText = Text("cc_erase"),
			}));
		}, &st::menuIconDelete);
		popup->popup(menu->mapToGlobal(QPoint(menu->width(), menu->height())));
	}

	Context listContext() override { return Context::History; }
	bool listScrollTo(int top, bool) override {
		const auto before = _scroll->scrollTop();
		_scroll->scrollToY(top);
		visible();
		return before != _scroll->scrollTop();
	}
	void listCancelRequest() override {
		_bar.checkBeforeCloseByEscape([=] {
			if (!_tabs.isHidden()) media();
			else controller()->showBackFromStack();
		});
	}
	void listDeleteRequest() override {}
	void listTryProcessKeyInput(not_null<QKeyEvent*>) override {}
	rpl::producer<Data::MessagesSlice> listSource(
			Data::MessagePosition around, int before, int after) override {
		auto slice = Data::MessagesSlice();
		const auto count = int(_matches ? _matches->size() : _archive.rows->size());
		const auto pos = _positions.find(around.fullId.msg);
		const auto center = (pos == _positions.end()) ? count
			: !_matches ? pos->second
			: int(std::lower_bound(_matches->begin(), _matches->end(), pos->second) - _matches->begin());
		const auto start = std::max(0, center - std::max(32, before));
		const auto end = std::min(count, center + std::max(32, after) + 1);
		slice.fullCount = count;
		slice.skippedBefore = start;
		slice.skippedAfter = count - end;
		for (auto i = start; i < end; ++i) {
			const auto id = materialize(_matches ? _matches->at(i) : i)->fullId();
			slice.ids.push_back(id);
			if (i == center) slice.nearestToAround = id;
		}
		return rpl::single(std::move(slice));
	}
	bool listAllowsMultiSelect() override { return false; }
	bool listIsItemGoodForSelection(not_null<HistoryItem*>) override { return false; }
	bool listIsLessInOrder(not_null<HistoryItem*> a, not_null<HistoryItem*> b) override {
		return _positions.at(a->id) < _positions.at(b->id);
	}
	void listSelectionChanged(SelectedItems &&) override {}
	void listMarkReadTill(not_null<HistoryItem*>) override {}
	void listMarkContentsRead(const base::flat_set<not_null<HistoryItem*>> &) override {}
	MessagesBarData listMessagesBar(const std::vector<not_null<Element*>> &, bool) override { return {}; }
	void listContentRefreshed() override {}
	void listUpdateDateLink(ClickHandlerPtr &link, not_null<Element*>) override {
		link = std::make_shared<LambdaClickHandler>(crl::guard(this, [=] { calendar(); }));
	}
	bool listElementHideReply(not_null<const Element*>) override { return false; }
	bool listElementShownUnread(not_null<const Element*>) override { return false; }
	bool listIsGoodForAroundPosition(not_null<const Element*>) override { return true; }
	void listSendBotCommand(const QString &, const FullMsgId &) override {}
	void listSearch(const QString &query, const FullMsgId &) override {
		_bar.showSearch();
		_search.setQuery(query);
	}
	void listHandleViaClick(not_null<UserData*>) override {}
	not_null<Ui::ChatTheme*> listChatTheme() override { return _theme.get(); }
	CopyRestrictionType listCopyRestrictionType(HistoryItem *) override {
		return (_archive.chat.restricted || !_history->peer->allowsForwarding())
			? CopyRestrictionType::Group : CopyRestrictionType::None;
	}
	CopyRestrictionType listCopyMediaRestrictionType(not_null<HistoryItem*> item) override {
		return listCopyRestrictionType(item);
	}
	CopyRestrictionType listSelectRestrictionType() override { return listCopyRestrictionType(nullptr); }
	auto listAllowedReactionsValue() -> rpl::producer<Data::AllowedReactions> override {
		return rpl::never<Data::AllowedReactions>();
	}
	auto listMakeReactionsManager(QWidget *, Fn<void(QRect)>) -> std::unique_ptr<Reactions::Manager> override {
		return nullptr;
	}
	void listShowPremiumToast(not_null<DocumentData*>) override {}
	void listOpenPhoto(not_null<PhotoData*> photo, FullMsgId context) override {
		controller()->openPhoto(photo, { .id = context, .showDrawButton = false });
	}
	void listOpenDocument(not_null<DocumentData*> doc, FullMsgId context, bool show) override {
		controller()->openDocument(doc, show, { .id = context, .showDrawButton = false });
	}
	void listPaintEmpty(QPainter &, const Ui::ChatPaintContext &) override {}
	QString listElementAuthorRank(not_null<const Element*>) override { return {}; }
	bool listElementHideTopicButton(not_null<const Element*>) override { return true; }
	History *listTranslateHistory() override { return nullptr; }
	void listAddTranslatedItems(not_null<TranslateTracker*>) override {}
	PreviewDestination listSendDestination() override { return { _history }; }
	Ui::ElasticScroll *listScrollArea() const override { return _scroll.get(); }
	bool listThanosEffectEnabled() const override { return false; }

	Archive _archive;
	History *_history;
	Ui::SearchFieldController _search{ QString() };
	Info::TopBar _bar;
	Ui::SettingsSlider _tabs;
	int _category = 0;
	bool _showMedia = false;
	std::unique_ptr<Ui::ElasticScroll> _scroll;
	Ui::FlatButton _button;
	ListWidget *_inner = nullptr;
	std::shared_ptr<Ui::ChatTheme> _theme;
	std::map<int, FullMsgId> _items;
	std::map<MsgId, int> _positions;
	std::map<QString, QString> _albums;
	std::shared_ptr<std::vector<int>> _matches;
	std::shared_ptr<std::atomic<int>> _ticket = std::make_shared<std::atomic<int>>(0);
};

class Memento final : public Window::SectionMemento {
public:
	explicit Memento(Archive archive) : _archive(std::move(archive)) {}
	object_ptr<Window::SectionWidget> createWidget(QWidget *parent, not_null<Controller*> window,
			Window::Column column, const QRect &geometry) override {
		if (column == Window::Column::Third || window->session().uniqueId() != _archive.chat.account) return nullptr;
		auto view = object_ptr<Section>(parent, window, _archive);
		view->start(geometry);
		return view;
	}
private:
	Archive _archive;
};

void ReadChat(Controller *controller, Chat c) {
	if (GuardChat(controller, controller->session().data().peer(Internal(c.peer)), [=] { ReadChat(controller, c); })) return;
	Load(c, crl::guard(controller, [=](Rows rows, qint64 bytes) {
		if (!rows) {
			controller->showToast(Text("failed"));
			return;
		}
		controller->showSection(std::make_shared<Memento>(Archive{ c, rows, bytes }));
	}));
}

class ChatRow final : public Ui::AbstractButton {
public:
	ChatRow(QWidget *parent, History *history, const Chat &chat)
	: AbstractButton(parent)
	, _history(history) {
		setPointerCursor(true);
		resize(1, st::defaultDialogRow.height);
		auto data = QJsonObject();
		auto date = chat.stamp;
		Query q(Database().connection(), "SELECT stamp,payload FROM chat_copy_items WHERE account=? AND peer=? ORDER BY mid DESC LIMIT 1", chat);
		if (Locked(history->peer)) {
			data.insert(u"text"_q, Text("chat_locked"));
		} else if (q.next()) {
			date = q.number(0);
			const auto last = Decode({ {}, 0, q.text(1) });
			data.insert(u"text"_q, Body(last).section('\n', 0, 0));
			data.insert(u"out"_q, last.value(u"out"_q));
			const auto from = last.value(u"author"_q).toString().toLongLong();
			if (from) data.insert(u"author"_q, QString::number(Internal(from).value));
			data.insert(u"name"_q, last.value(u"name"_q));
		} else {
			data.insert(u"text"_q, Text("cc_stamp").arg(Day(date)));
		}
		data.insert(u"copyTitle"_q, QString::fromStdString(chat.title));
		const auto item = MakeCopy(history, { {}, date,
			QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString() }, {});
		_id = item->fullId();
		_row = std::make_unique<Dialogs::FakeRow>(Dialogs::Key(), item, crl::guard(this, [=] { update(); }));
		history->owner().itemRemoved() | rpl::on_next([=](const HistoryItem *removed) {
			if (removed->fullId() == _id) _row.reset();
		}, lifetime());
	}
	~ChatRow() {
		_row.reset();
		if (const auto item = _history->owner().message(_id)) item->destroy();
	}

private:
	int resizeGetHeight(int width) override { return st::defaultDialogRow.height; }
	void paintEvent(QPaintEvent *) override {
		if (!_row) return;
		auto painter = QPainter(this);
		Dialogs::Ui::RowPainter::Paint(painter, _row.get(), {
			.st = &st::defaultDialogRow,
			.currentBg = st::dialogsBg,
			.now = crl::now(),
			.width = width(),
			.selected = isOver(),
			.search = true,
			.displayUnreadInfo = false,
		});
	}
	History *_history;
	FullMsgId _id;
	std::unique_ptr<Dialogs::FakeRow> _row;
};

} // namespace

void Library(Window::SessionController *controller) {
	controller->show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setObjectName(u"copy-library"_q);
		box->setTitle(Phrase("cc_title"));
		const auto chats = Db().list(controller->session().uniqueId());
		if (chats.empty()) box->addRow(object_ptr<Ui::FlatLabel>(box, Text("cc_empty"), st::boxLabel));
		for (const auto &chat : chats) {
			const auto history = controller->session().data().history(Internal(chat.peer));
			if (Locked(history->peer)) continue;
			const auto row = box->addRow(object_ptr<ChatRow>(box, history, chat), style::margins());
			row->setClickedCallback([=] { ReadChat(controller, chat); });
		}
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

} // namespace Memo::Copies
