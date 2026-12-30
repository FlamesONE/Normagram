#pragma once
#include "memo/chats.h"
#include "ui/empty_userpic.h"
#include "styles/style_dialogs.h"
#include "memo/copies.h"
#include "QtGui/QPainterPath"
#include "memo/search.h"
#include "QtGui/QMouseEvent"
#include "memo/author.h"
#include <QtCore/QTimer>
#include <QtWidgets/QStyledItemDelegate>
#include <QtWidgets/QScrollBar>
#include "history/history.h"
#include "history/history_item.h"
#include "memo/preferences.h"

#include "memo/catalog.h"
#include "memo/menu.h"
#include "memo/timeline.h"
#include "memo/strings.h"
#include "memo/media.h"
#include "data/data_session.h"
#include "data/data_peer.h"
#include "main/main_session.h"
#include "ui/layers/generic_box.h"
#include "ui/boxes/confirm_box.h"
#include "window/window_session_controller.h"
#include "styles/style_layers.h"
#include <QtWidgets/QFileDialog>
#include <QtWidgets/QComboBox>
#include <QtWidgets/QLineEdit>
#include <QtWidgets/QListWidget>
#include <QtWidgets/QPushButton>
#include <QtWidgets/QVBoxLayout>
#include <QtWidgets/QLabel>
#include <QtGui/QClipboard>
#include <QtGui/QPainter>
#include <QtGui/QGuiApplication>
#include <QtCore/QPointer>
#include <QtCore/QDateTime>

namespace Memo::Catalog {

inline QString ArchiveSize(qint64 bytes) {
	auto size = double(bytes);
	for (const auto unit : { "unit_bytes", "unit_kb", "unit_mb", "unit_gb" }) {
		if (size < 1024 || std::string_view(unit) == "unit_gb") {
			return QLocale().toString(size, 'f', bytes < 1024 ? 0 : 2) + ' ' + Text(unit);
		}
		size /= 1024;
	}
	return {};
}

class RowPainter final : public QStyledItemDelegate {
public:
	using QStyledItemDelegate::QStyledItemDelegate;
	void paint(QPainter *p, const QStyleOptionViewItem &option, const QModelIndex &index) const override {
		if (!index.data(Qt::UserRole).isValid()) {
			QStyledItemDelegate::paint(p, option, index);
			return;
		}
		p->save();
		const auto selected = option.state & QStyle::State_Selected;
		const auto &row = st::defaultDialogRow;
		const auto hover = option.state & QStyle::State_MouseOver;
		p->fillRect(option.rect, selected ? st::dialogsBgActive->c
			: hover ? st::dialogsBgOver->c : st::dialogsBg->c);
		const auto rect = option.rect.marginsRemoved(row.padding);
		const auto side = row.photoSize;
		index.data(Qt::DecorationRole).value<QIcon>().paint(p,
			QRect(rect.left(), rect.top(), side, side));
		const auto left = option.rect.left() + row.nameLeft;
		const auto thumb = index.data(Qt::UserRole + 4).value<QPixmap>();
		const auto gap = style::ConvertScale(10);
		const auto width = std::max(1, rect.right() - left - (thumb.isNull() ? 0 : side + gap));
		if (!thumb.isNull()) {
			const auto area = QRect(rect.right() - side, rect.center().y() - side / 2, side, side);
			const auto crop = std::min(thumb.width(), thumb.height());
			const auto source = QRect((thumb.width() - crop) / 2, (thumb.height() - crop) / 2, crop, crop);
			auto path = QPainterPath();
			const auto radius = style::ConvertScale(6);
			path.addRoundedRect(area, radius, radius);
			p->save();
			p->setRenderHint(QPainter::Antialiasing);
			p->setRenderHint(QPainter::SmoothPixmapTransform);
			p->setClipPath(path);
			p->drawPixmap(area, thumb, source);
			p->restore();
		}
		const auto clock = index.data(Qt::UserRole + 1).toString();
		const auto title = index.data(Qt::UserRole + 2).toString();
		const auto y = option.rect.top();
		const auto dateWidth = st::dialogsDateFont->width(clock);
		p->setFont(st::dialogsDateFont->f);
		p->setPen(selected ? st::dialogsDateFgActive->c : hover ? st::dialogsDateFgOver->c : st::dialogsDateFg->c);
		p->drawText(left + width - dateWidth, y + row.nameTop + st::semiboldFont->ascent, clock);
		p->setFont(st::semiboldFont->f);
		p->setPen(selected ? st::dialogsNameFgActive->c : hover ? st::dialogsNameFgOver->c : st::dialogsNameFg->c);
		p->drawText(left, y + row.nameTop + st::semiboldFont->ascent,
			st::semiboldFont->elided(title, std::max(1, width - dateWidth - st::dialogsDateSkip)));
		p->setFont(st::dialogsTextFont->f);
		p->setPen(selected ? st::dialogsTextFgActive->c : hover ? st::dialogsTextFgOver->c : st::dialogsTextFg->c);
		p->drawText(option.rect.left() + row.textLeft, y + row.textTop + st::dialogsTextFont->ascent,
			st::dialogsTextFont->elided(index.data().toString(), width));
		p->restore();
	}
};

class MessageList final : public QListWidget {
public:
	using QListWidget::QListWidget;
	QPoint lastClick;

private:
	void mouseReleaseEvent(QMouseEvent *e) override {
		lastClick = e->position().toPoint();
		QListWidget::mouseReleaseEvent(e);
	}
};

class FilterChoice final : public QComboBox {
public:
	using QComboBox::QComboBox;

private:
	void mousePressEvent(QMouseEvent *e) override {
		if (currentIndex() && e->position().x() >= width() - style::ConvertScale(24)) {
			setCurrentIndex(0);
		} else {
			QComboBox::mousePressEvent(e);
		}
	}
};

class Browser final : public Ui::RpWidget {
public:
	Browser(QWidget *parent, Window::SessionController *controller, Ui::GenericBox *box,
			Id initialPeer, QString query, Fn<void()> limit)
	: Ui::RpWidget(parent)
	, _controller(controller)
	, _box(box)
	, _initial(initialPeer)
	, _account(controller->session().uniqueId()) {
		const auto layout = new QVBoxLayout(this);
		layout->setContentsMargins(0, 0, 0, 0);
		layout->setSpacing(style::ConvertScale(8));
		const auto fg = st::windowFg->c.name();
		const auto dim = st::windowSubTextFg->c.name();
		const auto accent = st::windowActiveTextFg->c.name();
		const auto bg = st::windowBg->c.name();
		const auto soft = st::windowBgOver->c.name();
		setFont(st::normalFont->f);
		setStyleSheet(u"QWidget{color:%1;background:%2;font-family:'%7';font-size:%6px;} "
			"QLineEdit,QComboBox,QPushButton{background:%3;border:none;border-radius:8px;padding:7px;} "
			"QComboBox::drop-down{border:none;width:0px;} QPushButton:checked,QPushButton:hover,QComboBox:hover{color:white;background:%4;} "
			"QListWidget{border:none;outline:none;} QListWidget::item{padding:4px;border-radius:6px;}"
			"QListWidget::item:hover{background:%3;} QListWidget::item:selected{background:%4;color:white;}"
			"QLabel{color:%5;} QPushButton:disabled{color:%5;}"_q
			.arg(fg, bg, soft, accent, dim).arg(st::normalFont->f.pixelSize()).arg(st::normalFont->f.family()));
		const auto line = [&] {
			const auto result = new QHBoxLayout();
			result->setSpacing(style::ConvertScale(5));
			layout->addLayout(result);
			return result;
		};
		const auto button = [&](QHBoxLayout *row, const char *key, Fn<void()> click) {
			const auto b = new QPushButton(Text(key), this);
			b->setCursor(Qt::PointingHandCursor);
			row->addWidget(b);
			connect(b, &QPushButton::clicked, this, std::move(click));
			return b;
		};
		const auto top = line();
		_deleted = button(top, "arc_deleted", [=] { tab(false); });
		_edited = button(top, "arc_edited", [=] { tab(true); });
		_deleted->setCheckable(true);
		_edited->setCheckable(true);
		_deleted->setChecked(true);
		button(top, "cc_short", [=] { Copies::Library(_controller); })->setToolTip(Text("cc_title"));
		top->addStretch();
		_sort = new QComboBox(this);
		_sort->addItems({ Text("arc_removed"), Text("arc_sent") });
		top->addWidget(_sort);
		_search = new QLineEdit(query, this);
		_search->setPlaceholderText(Text("search"));
		_search->setClearButtonEnabled(true);
		layout->addWidget(_search);
		const auto filters = line();
		const auto combo = [&](const char *title) {
			const auto c = new FilterChoice(this);
			c->addItem(Text(title));
			c->setMinimumWidth(1);
			c->setSizePolicy(QSizePolicy::Ignored, QSizePolicy::Fixed);
			filters->addWidget(c, 1);
			return c;
		};
		_chat = combo("arc_chat");
		_author = combo("arc_author");
		_kind = combo("arc_kind");
		_period = combo("arc_period");
		for (const auto label : Types) _kind->addItem(Text(label) + u" ×"_q);
		for (const auto label : { "arc_today", "arc_week", "arc_month" }) _period->addItem(Text(label) + u" ×"_q);
		_reset = button(filters, "arc_reset", [=] { reset(); });
		_reset->setText(Text("arc_reset_short"));
		_reset->setToolTip(Text("arc_reset"));
		_reset->hide();
		_status = new QLabel(Text("arc_loading"), this);
		_status->setAlignment(Qt::AlignCenter);
		_status->setWordWrap(true);
		_empty = new QWidget(this);
		auto empty = new QVBoxLayout(_empty);
		empty->addStretch();
		empty->addWidget(_status);
		layout->addWidget(_empty, 1);
		_list = new MessageList(this);
		_sticky = new QLabel(_list->viewport());
		_sticky->setAttribute(Qt::WA_TransparentForMouseEvents);
		_sticky->setStyleSheet(u"padding:3px 6px;color:%1;background:%2;border-radius:6px;"_q.arg(accent, bg));
		_sticky->hide();
		connect(_list->verticalScrollBar(), &QScrollBar::valueChanged, this, [=](int offset) {
			const auto top = _list->itemAt(3, 1);
			_sticky->setVisible(offset && top && top->data(Qt::UserRole).isValid());
			if (top) {
				_sticky->setText(top->data(Qt::UserRole + 3).toString());
				_sticky->adjustSize();
				_sticky->move((_list->viewport()->width() - _sticky->width()) / 2, 0);
			}
		});
		_list->setItemDelegate(new RowPainter(_list));
		_list->setMouseTracking(true);
		_list->verticalScrollBar()->setStyleSheet(u"QScrollBar:vertical{width:6px;background:transparent;} QScrollBar::handle:vertical{background:#8393a3;border-radius:3px;min-height:22px;} QScrollBar::add-line,QScrollBar::sub-line{height:0;}"_q);
		_list->setSelectionMode(QAbstractItemView::ExtendedSelection);
		_list->setVerticalScrollMode(QAbstractItemView::ScrollPerPixel);
		layout->addWidget(_list, 1);
		_list->hide();
		_retry = new QPushButton(Text("arc_retry"), this);
		empty->addWidget(_retry, 0, Qt::AlignHCenter);
		empty->addStretch();
		_retry->hide();
		connect(_retry, &QPushButton::clicked, this, [=] { if (_index->ready) reset(); else load(); });
		const auto footer = line();
		_summary = new QLabel(this);
		footer->addWidget(_summary, 1);
		_more = button(footer, "next", [=] { append(); });
		_more->hide();
		const auto actions = line();
		_copy = button(actions, "arc_copy", [=] {
			auto lines = QStringList();
			for (const auto &row : chosen()) lines.push_back(row.body.isEmpty() ? row.filename : row.body);
			QGuiApplication::clipboard()->setText(lines.join(u"\n\n"_q));
		});
		_export = button(actions, "arc_export", [=] { save(); });
		_storage = button(actions, "arc_storage", [=] { storage(); });
		_remove = button(actions, "arc_remove", [=] { remove(); });
		_limit = button(line(), "arc_more", std::move(limit));
		_limit->setText(Text("arc_full") + u" · "_q + Text("arc_more"));
		_limit->hide();
		connect(_list, &QListWidget::itemClicked, this, [=](QListWidgetItem *item) {
			if (QGuiApplication::keyboardModifiers() & (Qt::ControlModifier | Qt::ShiftModifier | Qt::MetaModifier)) return;
			if (!item->data(Qt::UserRole).isValid()) return;
			const auto &row = _index->rows[item->data(Qt::UserRole).toInt()];
			const auto rect = _list->visualItemRect(item);
			const auto point = _list->lastClick - rect.topLeft();
			const auto start = st::defaultDialogRow.nameLeft;
			const auto end = start + st::semiboldFont->width(row.author);
			if (point.x() < start || (point.x() < end && point.y() < rect.height() / 2)) {
				const auto peer = RestoreAuthor(_controller->session().data(),
					PeerId(uint64(row.authorId.toULongLong())), row.author, row.authorAccess);
				if (peer) {
					const auto controller = _controller;
					_box->closeBox();
					controller->showPeerInfo(peer);
					return;
				}
			}
			open(row);
		});
		connect(_list, &QListWidget::itemSelectionChanged, this, [=] { summary(); });
		connect(_search, &QLineEdit::textChanged, this, [=] { refresh(); });
		for (const auto c : { _chat, _author, _kind, _period, _sort }) {
			connect(c, &QComboBox::currentIndexChanged, this, [=] { refresh(); });
		}
		resize(style::ConvertScale(520), style::ConvertScale(492));
		load();
	}
	~Browser() {
		_list->verticalScrollBar()->disconnect(this);
		_list->disconnect(this);
		_index->cancelled = true;
		if (_cancel) *_cancel = true;
	}
private:
	static constexpr auto Types = std::array{ "arc_text", "arc_photo", "arc_video", "arc_voice", "arc_sticker", "arc_file" };
	void load() {
		_index->cancelled = true;
		_filtered.clear();
		_list->clear();
		_index = std::make_shared<Index>();
		summary();
		_list->hide();
		_status->setText(Text("arc_loading"));
		_empty->show();
		_retry->hide();
		const auto root = Directory();
		const auto account = _account;
		const auto guard = QPointer<Browser>(this);
		const auto index = _index;
		crl::async([=] {
			Read(root, account, *index);
			crl::on_main([=] { if (guard && !index->cancelled) guard->loaded(); });
		});
	}
	void loaded() {
		if (!_index->ready) {
			_status->setText(Text("arc_error"));
			_retry->setText(Text("arc_retry"));
			_retry->show();
			return;
		}
		const auto maximum = qint64(Preferences().mediaLimitMB) * 1024 * 1024;
		if (maximum && Preferences().saveMedia) {
			const auto guard = QPointer<Browser>(this);
			AccountMedia(_account, false, [=](qint64 bytes) {
				if (guard) guard->_limit->setVisible(bytes >= maximum);
			});
		}
		_busy = true;
		auto chats = std::map<Id, QString>();
		auto authors = std::map<QString, QString>();
		std::erase_if(_index->rows, [=](const Entry &row) {
			return Locked(_controller->session().data().peer(PeerId(uint64(row.key.peer))));
		});
		for (auto &row : _index->rows) {
			const auto peer = _controller->session().data().peerLoaded(PeerId(uint64(row.key.peer)));
			if (peer && !peer->name().isEmpty()) row.chat = peer->name();
			if (const auto author = row.authorId.toULongLong()) {
				const auto from = _controller->session().data().peerLoaded(PeerId(uint64(author)));
				if (from && !from->name().isEmpty()) row.author = from->name();
			}
			if (row.chat.isEmpty()) row.chat = QString::number(row.key.peer);
			chats[row.key.peer] = row.chat;
			if (!row.authorId.isEmpty()) authors[row.authorId] = row.author;
		}
		if (_initial && !chats.count(_initial)) {
			const auto peer = _controller->session().data().peerLoaded(PeerId(uint64(_initial)));
			chats[_initial] = peer ? peer->name() : QString::number(_initial);
		}
		for (const auto c : { _chat, _author }) while (c->count() > 1) c->removeItem(1);
		for (const auto &[id, name] : chats) _chat->addItem(name + u" ×"_q, QString::number(id));
		for (const auto &[id, name] : authors) _author->addItem(name + u" ×"_q, id);
		if (_initial) _chat->setCurrentIndex(_chat->findData(QString::number(_initial)));
		_busy = false;
		refresh();
	}
	void tab(bool edits) {
		_deleted->setChecked(!edits);
		_edited->setChecked(edits);
		_sort->setItemText(0, Text(edits ? "arc_edit" : "arc_removed"));
		refresh();
	}
	void reset() {
		_busy = true;
		_search->clear();
		for (const auto c : { _chat, _author, _kind, _period }) c->setCurrentIndex(0);
		_busy = false;
		refresh();
	}
	qint64 date(const Entry &row) const {
		return _sort->currentIndex() ? row.sent : _edited->isChecked() ? row.edited : row.removed;
	}
	void refresh() {
		if (_busy || !_index->ready) return;
		const auto query = Fold(_search->text().trimmed());
		_initial = _chat->currentData().toString().toLongLong();
		const auto peer = _initial;
		const auto author = _author->currentData().toString();
		const auto days = std::array{ 0, 1, 7, 30 }[_period->currentIndex()];
		const auto since = QDate::currentDate().addDays(1 - days).startOfDay().toSecsSinceEpoch();
		const auto index = _index;
		const auto kind = _kind->currentIndex();
		const auto edits = _edited->isChecked();
		const auto sent = _sort->currentIndex() != 0;
		const auto guard = QPointer<Browser>(this);
		_request = std::make_shared<int>();
		const auto token = std::weak_ptr<int>(_request);
		const auto apply = [=](std::vector<int> matches, qint64 bytes) {
			_filtered = std::move(matches);
			_filteredBytes = bytes;
			display(!query.isEmpty() || peer || !author.isEmpty() || days || kind, peer, author, days, query);
		};
		crl::async([=] {
			const auto &rows = index->rows;
			auto matches = std::vector<int>();
			auto bytes = qint64();
			const auto date = [=](const Entry &row) { return sent ? row.sent : edits ? row.edited : row.removed; };
			for (auto i = 0; i < int(rows.size()); ++i) {
				if (token.expired() || index->cancelled) return;
				const auto &row = rows[i];
				if (!(edits ? row.changed : row.deleted)
					|| (peer && peer != row.key.peer) || (!author.isEmpty() && author != row.authorId)
					|| (kind && row.kind != kind - 1)
					|| (days && date(row) < since)) continue;
				if (!query.isEmpty() && !Fold(row.body + '\n' + row.note + '\n' + row.filename + '\n' + row.author + '\n' + row.chat)
					.contains(query) && !(edits && Fold(row.revisions).contains(query))) continue;
				matches.push_back(i);
				bytes += row.size + row.revisionBytes;
			}
			std::sort(matches.begin(), matches.end(), [&](int a, int b) {
				const auto x = date(rows[a]), y = date(rows[b]);
				return x != y ? x > y : rows[a].key > rows[b].key;
			});
			crl::on_main([=, matches = std::move(matches)]() mutable {
				if (guard && !token.expired() && !index->cancelled) apply(std::move(matches), bytes);
			});
		});
	}
	void display(bool filtered, Id peer, const QString &author, int days, const QString &query) {
		_reset->setVisible(!_filtered.empty() && int(bool(peer)) + !author.isEmpty() + int(bool(days)) + int(_kind->currentIndex() > 0) + !query.isEmpty() > 1);
		_list->clear();
		_sticky->hide();
		_day = {};
		_count = 0;
		_empty->setVisible(_filtered.empty());
		_list->setVisible(!_filtered.empty());
		_status->setText(Text(filtered ? "arc_none" : _edited->isChecked() ? "arc_no_edits" : "arc_first"));
		_retry->setVisible(filtered && _filtered.empty());
		_retry->setText(Text("arc_reset"));
		append();
		summary();
	}
	void append() {
		const auto until = std::min(_count + 35, int(_filtered.size()));
		while (_count < until) {
			const auto i = _filtered[_count++];
			const auto &row = _index->rows[i];
			const auto stamp = date(row);
			const auto time = stamp ? QDateTime::fromSecsSinceEpoch(stamp) : QDateTime();
			if (_count == 1 || _day != time.date()) {
				_day = time.date();
				const auto ago = _day.daysTo(QDate::currentDate());
				const auto title = !stamp ? Text("time_unknown") : !ago ? Text("arc_today")
					: ago == 1 ? Text("arc_yesterday") : _day.toString(u"dd.MM.yyyy"_q);
				_dayLabel = title;
				const auto group = new QListWidgetItem(title, _list);
				group->setForeground(st::windowActiveTextFg->c);
				group->setFlags(Qt::NoItemFlags | Qt::ItemIsEnabled);
			}
			auto body = row.body;
			if (row.kind == 3) {
				body = Text("arc_one_voice");
				if (row.duration) body += u", %1:%2"_q.arg(row.duration / 60).arg(row.duration % 60, 2, 10, QChar('0'));
			} else if (body.isEmpty()) {
				body = row.kind == 4 ? Text("arc_one_sticker") : row.kind == 1 ? Text("arc_one_photo")
					: row.filename.isEmpty() ? Text(Types[row.kind]) : row.filename;
			}

			const auto title = row.author == row.chat || row.author.isEmpty() ? row.chat : row.author + u" · "_q + row.chat;
			const auto item = new QListWidgetItem(_list);
			item->setData(Qt::UserRole, i);
			item->setSizeHint(QSize(1, st::defaultDialogRow.height));
			const auto side = st::defaultDialogRow.photoSize;
			auto avatar = QPixmap(side * style::DevicePixelRatio(), side * style::DevicePixelRatio());
			avatar.setDevicePixelRatio(style::DevicePixelRatio());
			avatar.fill(Qt::transparent);
			auto painter = QPainter(&avatar);
			const auto color = Ui::EmptyUserpic::ColorIndex(row.authorId.toULongLong());
			Ui::EmptyUserpic(Ui::EmptyUserpic::UserpicColor(color),
				row.author.isEmpty() ? row.chat : row.author).paintCircle(painter, 0, 0, side, side);
			painter.end();
			_list->setIconSize(QSize(side, side));
			if (const auto author = row.authorId.toULongLong()) {
				const auto peer = _controller->session().data().peerLoaded(PeerId(uint64(author)));
				if (peer) {
					auto view = peer->createUserpicView();
					if (!peer->useEmptyUserpic(view)) {
						avatar = QPixmap::fromImage(PeerData::GenerateUserpicImage(peer, view, side));
					}
				}
			}
			item->setIcon(QIcon(avatar));
			if (!row.thumbnail.isNull()) item->setData(Qt::UserRole + 4, QPixmap::fromImage(row.thumbnail));
			const auto clock = time.toString(u"HH:mm"_q);
			item->setData(Qt::UserRole + 1, (row.discovered && !_sort->currentIndex() && !_edited->isChecked()
				? Text("arc_before") : QString()) + clock);
			item->setData(Qt::UserRole + 2, title);
			item->setData(Qt::UserRole + 3, _dayLabel);
			item->setText(body.simplified());
			item->setToolTip(row.discovered && !_sort->currentIndex() && !_edited->isChecked()
				? Text("arc_found") + ' ' + time.toString() : body.left(512));
		}
		_more->setVisible(_count < int(_filtered.size()));
	}
	std::vector<Entry> chosen() const {
		auto result = std::vector<Entry>();
		for (const auto item : _list->selectedItems()) {
			if (item->data(Qt::UserRole).isValid()) result.push_back(_index->rows[item->data(Qt::UserRole).toInt()]);
		}
		if (result.empty()) for (const auto i : _filtered) result.push_back(_index->rows[i]);
		std::erase_if(result, [=](const Entry &row) {
			return Locked(_controller->session().data().peer(PeerId(uint64(row.key.peer))));
		});
		return result;
	}
	QString total(const std::vector<Entry> &rows, bool includeVersions = true) const {
		auto bytes = qint64(0);
		for (const auto &row : rows) bytes += row.size + (includeVersions ? row.revisionBytes : 0);
		return Text("arc_total").arg(rows.size()).arg(ArchiveSize(bytes));
	}
	void summary() {
		const auto selected = !_list->selectedItems().isEmpty();
		_summary->setVisible(!_filtered.empty());
		_summary->setText(selected ? total(chosen()) : Text("arc_total").arg(_filtered.size()).arg(ArchiveSize(_filteredBytes)));
		_copy->setVisible(selected);
		_remove->setVisible(selected);
		_export->setVisible(!_filtered.empty());
		_export->setText(Text(selected ? "arc_export" : "arc_export_all"));
		for (const auto b : { _copy, _remove, _export, _storage }) b->setEnabled(!_filtered.empty());
		if (_cancel) _export->setEnabled(false);
	}
	void open(const Entry &row) {
		if (Locked(_controller->session().data().peer(PeerId(uint64(row.key.peer))))) return;
		const auto peer = PeerId(uint64(row.key.peer));
		const auto id = MsgId(row.key.message);
		auto &session = _controller->session();
		if (_edited->isChecked()) {
			return ShowVersions(row.key, session.data().message(peer, id));
		}
		if (!session.data().peerLoaded(peer)) {
			_controller->show(Ui::MakeInformBox(row.body.isEmpty() ? row.filename : row.body));
			return;
		}
		const auto controller = _controller;
		_box->closeBox();
		auto params = Window::SectionShow(Window::SectionShow::Way::Forward);
		params.silentMissingMessage = true;
		controller->showPeerHistory(peer, params, id);
	}
	void save();
	void remove();
	void storage();
	Window::SessionController *_controller;
	Ui::GenericBox *_box;
	Id _initial, _account;
	std::shared_ptr<Index> _index = std::make_shared<Index>();
	std::shared_ptr<std::atomic<bool>> _cancel;
	QPushButton *_deleted, *_edited, *_copy, *_remove, *_export, *_storage, *_retry, *_reset, *_more, *_limit;
	QComboBox *_chat, *_author, *_kind, *_period, *_sort;
	QLineEdit *_search;
	MessageList *_list;
	QLabel *_sticky;
	QString _dayLabel;
	QWidget *_empty;
	QLabel *_status, *_summary;
	std::vector<int> _filtered;
	std::shared_ptr<int> _request;
	qint64 _filteredBytes = 0;
	int _count = 0;
	bool _busy = false;
	QDate _day;
};

} // namespace Memo::Catalog

namespace Memo::Catalog {

inline void Browser::save() {
	const auto rows = chosen();
	const auto guard = QPointer<Browser>(this);
	_controller->show(Ui::MakeConfirmBox({
		.text = total(rows, false),
		.confirmed = [=] {
			if (!guard) return;
			auto format = QString();
			const auto path = QFileDialog::getSaveFileName(guard, Text("arc_export"), u"Normagram"_q,
				u"HTML (*.html);;JSON (*.json)"_q, &format);
			if (!guard || path.isEmpty()) return;
			const auto html = !path.endsWith(u".json"_q, Qt::CaseInsensitive) && !format.startsWith(u"JSON");
			const auto cancel = guard->_cancel = std::make_shared<std::atomic<bool>>(false);
			guard->_export->setEnabled(false);
			guard->_summary->setText(Text("arc_busy"));
			crl::async([=] {
				const auto ok = Export(rows, path, html, cancel);
				crl::on_main([=] {
					if (guard) {
						guard->_cancel.reset();
						guard->summary();
						guard->_controller->showToast(Text(ok ? "done" : "failed"));
					}
				});
			});
		},
		.confirmText = Text("arc_write"),
	}));
}

inline void Browser::remove() {
	const auto rows = chosen();
	const auto guard = QPointer<Browser>(this);
	_controller->show(Ui::MakeConfirmBox({
		.text = Text("arc_remove_confirm").arg(rows.size()) + '\n' + total(rows),
		.confirmed = [=] {
			if (!guard) return;
			const auto state = std::make_shared<int>(0);
			const auto timer = new QTimer(guard);
			QObject::connect(timer, &QTimer::timeout, guard, [=] {
				const auto end = std::min(*state + 15, int(rows.size()));
				while (*state < end) {
					const auto key = rows[(*state)++].key;
					if (!Database().remove(key)) {
						guard->_controller->showToast(Text("failed"));
						timer->stop();
						break;
					}
					EraseMedia(key, true);
					if (const auto history = guard->_controller->session().data().historyLoaded(PeerId(uint64(key.peer)))) {
						if (const auto item = ScrollTarget(history, MsgId(key.message))) {
							history->owner().notifyItemsAboutToBeDestroyed({ item });
							item->destroy();
						}
					}
				}
				guard->_summary->setText(QString::number(*state) + u" / "_q + QString::number(rows.size()));
				if (*state == int(rows.size()) || !timer->isActive()) {
					timer->stop();
					timer->deleteLater();
					guard->load();
				}
			});
			timer->start(1);
		},
		.confirmText = Text("arc_clear"),
		.cancelText = Text("arc_cancel"),
	}));
}

inline void Browser::storage() {
	const auto rows = chosen();
	auto totals = std::map<QString, qint64>();
	for (const auto &row : rows) {
		totals[row.chat] += row.size + row.revisionBytes;
		totals[Text(Types[row.kind])] += row.size;
		totals[Text("versions")] += row.revisionBytes;
	}
	auto body = total(rows);
	for (const auto &[name, bytes] : totals) {
		if (bytes) body += '\n' + name + u" · "_q + ArchiveSize(bytes);
	}
	const auto guard = QPointer<Browser>(this);
	_controller->show(Ui::MakeConfirmBox({
		.text = TextWithEntities{ body },
		.confirmed = [=] {
			if (!guard) return;
			for (const auto &row : rows) EraseMedia(row.key, true);
			AccountMedia(guard->_account, false, [=](qint64) {
				if (guard) guard->load();
			});
		},
		.confirmText = Text("arc_files"),
		.cancelText = Text("arc_cancel"),
	}));
}

} // namespace Memo::Catalog
