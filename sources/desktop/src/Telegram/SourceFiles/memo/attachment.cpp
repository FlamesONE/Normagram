#include "memo/copy_items.h"
#include "memo/once.h"
#include "memo/attachment.h"

#include "base/random.h"
#include "data/data_document.h"
#include "data/stickers/data_stickers_set.h"
#include "data/data_peer.h"
#include "data/data_photo.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_session.h"
#include "memo/media.h"
#include "memo/timeline.h"
#include "ui/image/image_location_factory.h"
#include "ui/image/image_prepare.h"

#include <QtCore/QFileInfo>
#include <QtCore/QJsonObject>

namespace Memo {
namespace {

QVector<MTPDocumentAttribute> Attributes(const QJsonObject &data) {
	auto result = QVector<MTPDocumentAttribute>();
	const auto name = data.value(u"filename"_q).toString();
	if (!name.isEmpty()) {
		result.push_back(MTP_documentAttributeFilename(MTP_string(name)));
	}
	const auto duration = data.value(u"duration"_q).toDouble() / 1000.;
	const auto mime = data.value(u"mime"_q).toString().toLower();
	const auto sticker = data.value(u"sticker"_q).toBool(
		mime == u"application/x-tgsticker"
		|| (mime == u"image/webp" && name.toLower() == u"sticker.webp")
		|| (mime == u"video/webm" && name.toLower() == u"sticker.webm"));
	const auto width = data.value(u"width"_q).toInt();
	const auto height = data.value(u"height"_q).toInt();
	if (sticker || data.value(u"animated"_q).toBool()) {
		result.push_back(MTP_documentAttributeImageSize(
			MTP_int(width > 0 ? width : 512),
			MTP_int(height > 0 ? height : 512)));
		if (sticker) {
			result.push_back(MTP_documentAttributeSticker(
				MTP_flags(0),
				MTP_string(data.value(u"stickerEmoji"_q).toString()),
				Data::InputStickerSet({
					data.value(u"stickerSetId"_q).toString().toULongLong(),
					data.value(u"stickerSetHash"_q).toString().toULongLong(),
					data.value(u"stickerSetName"_q).toString(),
				}),
				MTPMaskCoords()));
		} else {
			result.push_back(MTP_documentAttributeAnimated());
		}
	} else if (data.value(u"voice"_q).toBool() || data.value(u"audio"_q).toBool()) {
		using Flag = MTPDdocumentAttributeAudio::Flag;
		const auto wave = QByteArray::fromBase64(data.value(u"waveform"_q).toString().toLatin1());
		const auto flags = data.value(u"voice"_q).toBool()
			? Flag::f_voice | (wave.isEmpty() ? Flag() : Flag::f_waveform)
			: Flag::f_title | Flag::f_performer;
		result.push_back(MTP_documentAttributeAudio(
			MTP_flags(flags),
			MTP_int(int(duration)),
			MTP_string(data.value(u"title"_q).toString()),
			MTP_string(data.value(u"performer"_q).toString()),
			MTP_bytes(wave)));
	} else if (data.value(u"video"_q).toBool()) {
		using Flag = MTPDdocumentAttributeVideo::Flag;
		const auto round = data.value(u"round"_q).toBool();
		result.push_back(MTP_documentAttributeVideo(
			MTP_flags(round ? Flag::f_round_message : Flag()),
			MTP_double(duration),
			MTP_int(data.value(u"width"_q).toInt()),
			MTP_int(data.value(u"height"_q).toInt()),
			MTPint(),
			MTPdouble(),
			MTPstring(), MTPVideoMessageDisplayMetadata()));
	}
	return result;
}

} // namespace

void Attachment::Restore(HistoryItem *item, Key key, const QJsonObject &data, QString file) {
	const auto path = !file.isEmpty() ? file : data.contains(u"expiredAt"_q) ? Once::Path(key) : MediaPath(key);
	if (item->media() || !QFileInfo::exists(path)) {
		return;
	}
	auto &owner = item->history()->owner();
	if (data.value(u"photo"_q).toBool()) {
		const auto weak = base::make_weak(&item->history()->session());
		const auto id = item->fullId();
		crl::async([=] {
			auto read = Images::Read({ .path = path, .returnContent = true });
			if (read.image.isNull() || read.content.isEmpty()) {
				return;
			}
			const auto image = Images::FromImageInMemory(
				read.image,
				"JPG",
				std::move(read.content));
			crl::on_main(weak, [=] {
				auto &owner = weak->data();
				const auto local = owner.message(id);
				if (!local || local->media() || (!IsCopy(local) && Original(local) != MsgId(key.message))) {
					return;
				}
				const auto photo = owner.photo(
					base::RandomValue<PhotoId>(),
					0,
					{},
					local->date(),
					0,
					false,
					{},
					{},
					image,
					image,
					{},
					{},
					0);
				local->_media = std::make_unique<Data::MediaPhoto>(
					local,
					photo,
					Data::MediaPhoto::Args{ .spoiler = data.value(u"spoiler"_q).toBool() });
				Ready(local, data);
			});
		});
	} else {
		const auto bytes = QByteArray::fromBase64(
			data.value(u"thumbnail"_q).toString().toLatin1());
		const auto thumbnail = Images::FromImageInMemory(
			QImage::fromData(bytes, "JPEG"), "JPEG", bytes);
		const auto document = owner.document(
			base::RandomValue<DocumentId>(),
			0,
			{},
			item->date(),
			Attributes(data),
			data.value(u"mime"_q).toString(),
			{},
			thumbnail,
			{},
			false,
			0,
			QFileInfo(path).size());
		document->setLocation(Core::FileLocation(path));
		item->_media = std::make_unique<Data::MediaFile>(
			item,
			document,
			Data::MediaFile::Args{ .spoiler = data.value(u"spoiler"_q).toBool() });
		Ready(item, data);
	}
}

void Attachment::Ready(HistoryItem *item, const QJsonObject &data) {
	item->setText(ArchivedText(item));
	if (Once::Retained(item)) {
		if (const auto live = item->history()->owner().message(item->history()->peer->id, Original(item))) {
			item->history()->owner().requestItemResize(live);
		}
	}
	if (const auto album = data.value(u"album"_q).toString().toULongLong()) {
		item->setGroupId(MessageGroupId::FromRaw(
			item->history()->peer->id,
			album ^ (uint64(1) << 63),
			false));
	}
	item->history()->owner().requestItemViewRefresh(item);
}

} // namespace Memo
