#pragma once
#include "styles/style_menu_icons.h"
#include "memo/desktop.h"
#include "memo/chats.h"
#include "memo/once.h"
#include "memo/media.h"
#include "memo/strings.h"
#include "memo/archive.h"
#include "memo/timeline.h"
#include "history/history_item_components.h"
#include "data/data_photo.h"
#include "data/data_photo_media.h"
#include "ui/image/image.h"
#include "ui/widgets/checkbox.h"
#include "boxes/translate_box.h"
#include "lang/translate_mtproto_provider.h"
#include "lang/translate_provider.h"
#include <QtCore/QSettings>

namespace Memo {
namespace {

bool CanCapture(HistoryItem *item) {
	return item && !item->forbidsSaving() && !Once::Retained(item)
		&& !ProtectedSource(item) && !Locked(item->history()->peer)
		&& item->history()->peer->allowsForwarding()
		&& (!item->media() || !item->media()->ttlSeconds());
}

void TranslateInline(Window::SessionController *c, HistoryItem *item) {
	const auto id = item->fullId();
	const auto run = crl::guard(c, [=] {
		const auto current = c->session().data().message(id);
		if (!current || !CanCapture(current) || !current->isRegular()) return;
		const auto lang = Ui::ChooseTranslateTo(current->history());
		if (!current->translationShowRequiresRequest(lang)) return;
		const auto provider = std::shared_ptr<Ui::TranslateProvider>(Ui::CreateMTProtoTranslateProvider(&c->session(), {}));
		auto request = Ui::PrepareTranslateProviderRequest(provider.get(), current->history()->peer, current->id, current->originalText());
		provider->request(std::move(request), lang, crl::guard(c, [=](Ui::TranslateProviderResult result) {
			crl::on_main([provider] {});
			if (const auto live = c->session().data().message(id)) {
				live->translationDone(lang, result.text.value_or(TextWithEntities()));
				if (result.text) (void)live->translationShowRequiresRequest(lang);
				else c->showToast(Text("failed"));
			}
		}));
	});
	const auto path = Directory() + u"device.ini"_q;
	if (QSettings(path, QSettings::IniFormat).value(u"telegram_translation"_q).toBool()) return run();
	c->show(Ui::MakeConfirmBox({
		.text = Text("send_translation"),
		.confirmed = [=] {
			QSettings(path, QSettings::IniFormat).setValue(u"telegram_translation"_q, true);
			run();
		},
		.confirmText = Text("inline_translate"),
	}));
}

struct PictureOptions {
	bool names = true;
	bool avatars = true;
	bool times = true;
	bool background = true;
};

QImage Picture(Window::SessionController *c, const MessageIdsList &ids, PictureOptions options) {
	constexpr auto width = 540;
	constexpr auto padding = 16;
	const auto left = options.avatars ? 68 : padding;
	const auto available = width - left - 3 * padding;
	const auto font = st::normalFont->f;
	const auto flags = Qt::TextWrapAnywhere | Qt::AlignLeft | Qt::AlignTop;
	const auto metrics = QFontMetrics(font);
	auto top = padding;
	struct Line {
		HistoryItem *item;
		QString body;
		QImage photo;
		QRect bounds;
	};
	auto rows = std::vector<Line>();
	for (const auto id : ids) {
		const auto item = c->session().data().message(id);
		if (!CanCapture(item)) return {};
		auto text = item->originalText().text;
		auto photo = QImage();
		if (const auto media = item->media()) {
			if (const auto data = media->photo()) {
				const auto view = data->createMediaView();
				if (const auto image = view->image(Data::PhotoSize::Large)) {
					photo = image->original().scaled(available, 300, Qt::KeepAspectRatio, Qt::SmoothTransformation);
				}
			}
			if (photo.isNull()) text.prepend(Text("shot_file") + (text.isEmpty() ? QString() : u"\n"_q));
		}
		const auto height = 2 * padding + (options.names ? metrics.height() + 5 : 0)
			+ metrics.boundingRect(QRect(0, 0, available, 8192), flags, text).height()
			+ (options.times ? metrics.height() + 4 : 0) + photo.height();
		if (top + height > 8192) return {};
		rows.push_back({ item, text, photo, QRect(left, top, width - left - padding, height) });
		top += height + 8;
	}
	auto result = QImage(width, top + 8, QImage::Format_ARGB32_Premultiplied);
	result.fill(options.background ? st::windowBgOver->c : QColor(Qt::transparent));
	auto p = QPainter(&result);
	p.setRenderHint(QPainter::Antialiasing);
	p.setFont(font);
	for (const auto &line : rows) {
		const auto item = line.item;
		p.setPen(Qt::NoPen);
		p.setBrush(st::windowBg);
		p.drawRoundedRect(line.bounds, 14, 14);
		auto area = line.bounds.adjusted(padding, padding, -padding, -padding);
		if (options.avatars) {
			auto view = item->from()->createUserpicView();
			item->from()->paintUserpic(p, view, padding, line.bounds.y(), 40);
		}
		if (options.names) {
			p.setPen(st::windowActiveTextFg->c);
			p.drawText(area, Qt::AlignTop, metrics.elidedText(item->from()->name(), Qt::ElideRight, available));
			area.setTop(area.top() + metrics.height() + 5);
		}
		if (!line.photo.isNull()) {
			p.drawImage(area.topLeft(), line.photo);
			area.setTop(area.top() + line.photo.height());
		}
		p.setPen(st::windowFg->c);
		p.drawText(area, flags, line.body);
		if (options.times) {
			p.setPen(st::windowSubTextFg->c);
			p.drawText(area, Qt::AlignBottom | Qt::AlignRight, QDateTime::fromSecsSinceEpoch(item->date()).toString(u"HH:mm"_q));
		}
	}
	return result;
}

void PictureBox(Window::SessionController *c, MessageIdsList ids) {
	c->show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("shot"));
		const auto preview = box->addRow(object_ptr<Ui::RpWidget>(box), st::boxRowPadding);
		preview->resize(1, style::ConvertScale(235));
		const auto options = box->lifetime().make_state<PictureOptions>();
		const auto image = box->lifetime().make_state<QImage>();
		const auto refresh = [=] {
			*image = Picture(c, ids, *options);
			preview->update();
		};
		preview->paintRequest() | rpl::on_next([=] {
			auto p = QPainter(preview);
			if (image->isNull()) return void(p.drawText(preview->rect(), Qt::AlignCenter, Text("shot_limit")));
			const auto size = image->size().scaled(preview->size(), Qt::KeepAspectRatio);
			p.setRenderHint(QPainter::SmoothPixmapTransform);
			p.drawImage(QRect((preview->width() - size.width()) / 2, 0, size.width(), size.height()), *image);
		}, preview->lifetime());
		const auto flag = [=](const char *key, bool PictureOptions::*member) {
			const auto check = box->addRow(object_ptr<Ui::Checkbox>(box, Phrase(key), true, st::defaultBoxCheckbox), st::boxRowPadding);
			check->checkedChanges() | rpl::on_next([=](bool value) { options->*member = value; refresh(); }, box->lifetime());
		};
		flag("shot_names", &PictureOptions::names);
		flag("shot_avatars", &PictureOptions::avatars);
		flag("shot_time", &PictureOptions::times);
		flag("shot_bg", &PictureOptions::background);
		refresh();
		box->addButton(Phrase("arc_copy"), [=] {
			refresh();
			if (!image->isNull()) QGuiApplication::clipboard()->setImage(*image);
		});
		box->addButton(Phrase("save"), [=] {
			const auto file = QFileDialog::getSaveFileName(box, Text("save"), u"Messages.png"_q, u"PNG (*.png)"_q);
			if (file.isEmpty()) return;
			refresh();
			if (image->isNull() || !image->save(file, "PNG")) c->showToast(Text("failed"));
		});
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

} // namespace

QString SavedFile(HistoryItem *item) {
	if (!CanCapture(item)) return {};
	const auto id = Original(item);
	if (!id) return {};
	const auto path = MediaPath(Identity(item->history(), id));
	const auto info = QFileInfo(path);
	return info.isFile() && !info.isSymLink() ? path : QString();
}

void SnapshotAction(Ui::PopupMenu *menu, Window::SessionController *c, MessageIdsList ids) {
	if (ids.empty() || !ranges::all_of(ids, [=](FullMsgId id) { return CanCapture(c->session().data().message(id)); })) return;
	menu->addAction(Text("shot"), crl::guard(c, [=] { PictureBox(c, ids); }), &st::menuIconPhoto);
}

} // namespace Memo
