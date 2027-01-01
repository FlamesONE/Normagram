#include "apiwrap.h"
#include "data/data_messages.h"
#include "history/history_item_helpers.h"
#include <QtGui/QGuiApplication>
#include <QtCore/QTimer>
#include "memo/alerts.h"
#include "memo/copies.h"
#include "memo/author.h"
#include "memo/strings.h"
#include "window/window_session_controller.h"
#include "window/window_controller.h"
#include "core/application.h"
#include "memo/ghost.h"
#include "data/data_photo_media.h"
#include "memo/reconciliation.h"
#include "memo/rules.h"
#include "memo/timeline.h"
#include "memo/media.h"
#include "memo/archive.h"

#include "base/unixtime.h"
#include "data/data_chat.h"
#include "data/data_channel.h"
#include "data/data_document.h"
#include "data/data_document_media.h"
#include "data/data_message_reaction_id.h"
#include "data/data_poll.h"
#include "data/data_user.h"
#include "data/data_web_page.h"
#include "ui/image/image.h"
#include <QtCore/QBuffer>
#include "data/data_media_types.h"
#include "data/data_peer.h"
#include "data/data_photo.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "history/history_item_components.h"
#include "main/main_session.h"
#include "memo/preferences.h"

#include <QtCore/QTimer>
#include <QtCore/QUuid>
#include <QtCore/QJsonArray>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonObject>

namespace Memo {
namespace {

const QString &RunId() {
	static const auto id = QUuid::createUuid().toString();
	return id;
}

bool Eligible(HistoryItem *item) {
	return Live(item)
		&& (Preferences().saveBots
			|| (!item->from()->isBot() && !item->history()->peer->isBot()));
}

} // namespace

QJsonObject Snapshot(HistoryItem *item) {
	const auto text = item->isService()
		? item->notificationText()
		: item->originalText();
	auto entities = QJsonArray();
	for (const auto &entity : text.entities) {
		entities.append(QJsonArray{
			int(entity.type()),
			entity.offset(),
			entity.length(),
			entity.data(),
		});
	}
	const auto reply = item->replyToFullId();
	auto data = QJsonObject{
		{ u"text"_q, text.text },
		{ u"run"_q, RunId() },
		{ u"chatName"_q, item->history()->peer->name() },
		{ u"service"_q, item->isService() },
		{ u"entities"_q, entities },
		{ u"author"_q, QString::number(item->from()->id.value) },
		{ u"name"_q, item->from()->name() },
		{ u"out"_q, item->out() },
		{ u"bot"_q, item->from()->isBot() || item->history()->peer->isBot() },
		{ u"expires"_q, int(item->ttlDestroyAt()) },
		{ u"reply"_q, int(reply.msg.bare) },
		{ u"replyPeer"_q, QString::number(reply.peer.value) },
		{ u"quote"_q, item->replyTo().quote.text },
		{ u"sublist"_q, QString::number(item->sublistPeerId().value) },
		{ u"album"_q, QString::number(item->groupId().value) },
		{ u"topic"_q, int(item->topicRootId().bare) },
	};
	if (item->from()->isLoaded()) {
		if (const auto hash = AuthorHash(item->from())) {
			data.insert(u"authorAccessHash"_q, QString::number(hash));
		}
	}
	if (!item->out() && item->history()->inboxReadTillKnown()) {
		data.insert(u"readByMe"_q, !item->unread(item->history()));
	}
	auto rank = item->fromRank();
	const auto peer = item->history()->peer;
	const auto chat = peer->asChat();
	const auto channel = peer->asMegagroup();
	const auto ranks = chat ? &chat->memberRanks
		: channel ? &channel->mgInfo->memberRanks : nullptr;
	if (ranks && item->author()->isUser()) {
		const auto i = ranks->find(peerToUser(item->author()->id));
		if (i != ranks->end() && !i->second.isEmpty()) {
			rank = i->second;
		}
	}
	data.insert(u"rank"_q, rank);
	data.insert(u"boosts"_q, item->boostsApplied());
	data.insert(u"post"_q, item->isPost());
	if (item->forbidsSaving()) data.insert(u"protected"_q, true);
	if (const auto via = item->viaBot()) {
		data.insert(u"viaBotId"_q, QString::number(peerToUser(via->id).bare));
		data.insert(u"viaBotName"_q, via->username());
	}
	if (const auto sign = item->Get<HistoryMessageSigned>()) {
		data.insert(u"postAuthor"_q, sign->author);
		data.insert(u"anonymousRank"_q, sign->isAnonymousRank);
	}
	if (item->viewsCount() > 0) {
		data.insert(u"views"_q, item->viewsCount());
	}
	if (const auto target = reply ? item->history()->owner().message(reply) : nullptr) {
		data.insert(u"replyName"_q, target->from()->name());
		data.insert(u"replyText"_q, target->notificationText().text.left(256));
	}
	if (const auto markup = item->inlineReplyMarkup()) {
		auto buttons = QJsonArray();
		for (const auto &row : markup->data.rows) {
			auto line = QStringList();
			for (const auto &button : row) {
				line.push_back(button.text);
			}
			buttons.append(line.join(u"   ·   "_q));
		}
		data.insert(u"buttons"_q, buttons);
	}
	auto reactions = QJsonArray();
	for (const auto &reaction : item->reactions()) {
		reactions.append(QJsonObject{
			{ u"emoji"_q, reaction.id.paid() ? u"⭐"_q : reaction.id.emoji() },
			{ u"customId"_q, QString::number(reaction.id.custom()) },
			{ u"count"_q, reaction.count },
		});
	}
	data.insert(u"reactions"_q, reactions);
	if (const auto edited = item->Get<HistoryMessageEdited>()) {
		data.insert(u"edited"_q, int(edited->date));
	}
	if (const auto fwd = item->Get<HistoryMessageForwarded>()) {
		data.insert(u"forwardDate"_q, int(fwd->originalDate));
		data.insert(u"forwardId"_q, int(fwd->originalId.bare));
		data.insert(u"signature"_q, fwd->originalPostAuthor);
		if (const auto sender = fwd->originalSender) {
			data.insert(u"forwardPeer"_q, QString::number(sender->id.value));
			data.insert(u"forwardName"_q, sender->name());
		} else if (const auto &hidden = fwd->originalHiddenSenderInfo) {
			data.insert(u"forwardName"_q, hidden->name);
		}
	}
	if (const auto media = item->media()) {
		data.insert(u"kind"_q, media->notificationText().text);
		data.insert(u"timed"_q, bool(media->ttlSeconds()));
		data.insert(u"spoiler"_q, media->hasSpoiler());
		if (const auto page = media->webpage()) {
			data.insert(u"preview"_q, QStringList{
				page->siteName, page->title, page->description.text,
			}.join('\n').trimmed());
		} else if (const auto poll = media->poll()) {
			auto lines = QStringList{ poll->question.text };
			for (const auto &answer : poll->answers) {
				lines.push_back(u"• %1 (%2)"_q.arg(answer.text.text).arg(answer.votes));
			}
			data.insert(u"preview"_q, lines.join('\n'));
		} else if (media->location() || media->sharedContact()) {
			data.insert(u"preview"_q, media->clipboardText().rich.text);
		} else if (const auto dice = dynamic_cast<Data::MediaDice*>(media)) {
			data.insert(u"preview"_q, dice->emoji() + ' ' + QString::number(dice->value()));
		}
		const auto identify = [&](uint64 id, Storage::Cache::Key key) {
			data.insert(u"mediaId"_q, QString::number(id));
			if (key) {
				data.insert(u"cacheHigh"_q, QString::number(key.high));
				data.insert(u"cacheLow"_q, QString::number(key.low));
			}
		};
		const auto preview = [&](Image *thumb) {
			if (!thumb) return;
			auto buffer = QBuffer();
			buffer.open(QIODevice::WriteOnly);
			if (thumb->original().scaled(160, 160, Qt::KeepAspectRatio).save(&buffer, "JPEG", 75)) {
				data.insert(u"thumbnail"_q, QString::fromLatin1(buffer.data().toBase64()));
			}
		};
		if (const auto doc = media->document()) {
			identify(doc->id, doc->cacheKey());
			const auto view = doc->createMediaView();
			preview(view->thumbnail() ? view->thumbnail() : view->thumbnailInline());
			const auto sticker = doc->sticker();
			data.insert(u"sticker"_q, bool(sticker));
			if (sticker) {
				data.insert(u"stickerEmoji"_q, sticker->alt);
				data.insert(u"stickerSetId"_q, QString::number(sticker->set.id));
				data.insert(u"stickerSetHash"_q, QString::number(sticker->set.accessHash));
				data.insert(u"stickerSetName"_q, sticker->set.shortName);
			} else if (const auto song = doc->song()) {
				data.insert(u"audio"_q, true);
				data.insert(u"title"_q, song->title);
				data.insert(u"performer"_q, song->performer);
			} else if (const auto voice = doc->voice(); voice
				&& !voice->waveform.empty() && voice->waveform.front() >= 0) {
				data.insert(u"waveform"_q, QString::fromLatin1(
					documentWaveformEncode5bit(voice->waveform).toBase64()));
			}
			data.insert(u"animated"_q, doc->isAnimation() && !doc->isVideoMessage());
			data.insert(u"filename"_q, doc->filename());
			data.insert(u"bytes"_q, QString::number(doc->size));
			data.insert(u"mime"_q, doc->mimeString());
			data.insert(u"voice"_q, doc->isVoiceMessage());
			data.insert(u"round"_q, doc->isVideoMessage());
			data.insert(u"video"_q, doc->isVideoFile() || doc->isVideoMessage());
			data.insert(u"duration"_q, double(doc->duration()));
			data.insert(u"width"_q, doc->dimensions.width());
			data.insert(u"height"_q, doc->dimensions.height());
		} else if (const auto photo = media->photo()) {
			identify(photo->id, photo->location(Data::PhotoSize::Large).file().cacheKey());
			const auto view = photo->createMediaView();
			const auto thumb = view->image(Data::PhotoSize::Small);
			preview(thumb ? thumb : view->thumbnailInline());
			data.insert(u"bytes"_q, QString::number(
				photo->imageByteSize(Data::PhotoSize::Large)));
			data.insert(u"filename"_q, u"photo.jpg"_q);
			data.insert(u"photo"_q, true);
		}
	}
	return data;
}

namespace {

std::string Encode(const QJsonObject &data) {
	return QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString();
}

Record Serialize(HistoryItem *item, TimeId date) {
	auto data = Snapshot(item);
	data.insert(u"lastSeenAt"_q, int(base::unixtime::now()));
	return {
		Identity(item->history(), item->id),
		date,
		Encode(data),
	};
}

bool Expired(const QJsonObject &data) {
	const auto when = data.value(u"expires"_q).toInt();
	return (when && when <= base::unixtime::now())
		|| data.value(u"timed"_q).toBool();
}

bool SaveDeletion(const Record &row, QJsonObject data, bool found, bool own = false) {
	const auto now = int(base::unixtime::now());
	data.insert(u"deletedAt"_q, now);
	data.insert(u"deletedHow"_q, found ? u"found"_q : u"live"_q);
	if (found) {
		const auto seen = data.value(u"lastSeenAt"_q).toInt();
		const auto state = peerIsChannel(PeerId(uint64(row.key.peer)))
			? 0 : Reconciliation::stateDate();
		data.insert(u"deletedAfter"_q, std::max({
			int(row.date), seen <= now ? seen : 0, state <= now ? state : 0 }));
		if (!data.value(u"readByMe"_q).toBool()) {
			data.remove(u"readByMe"_q);
		}
	}
	if (own) {
		data.insert(u"deletedByMe"_q, true);
	}
	return Database().deleted({ row.key, row.date, Encode(data) });
}

bool SameContent(const QJsonObject &left, const QJsonObject &right) {
	for (const auto key : { u"text"_q, u"entities"_q, u"photo"_q }) {
		if (left.value(key) != right.value(key)) return false;
	}
	const auto a = left.value(u"mediaId"_q);
	const auto b = right.value(u"mediaId"_q);
	if (a.isString() && b.isString()) return a == b;
	for (const auto key : { u"filename"_q, u"mime"_q, u"bytes"_q }) {
		if (left.value(key) != right.value(key)) return false;
	}
	return true;
}

void SaveVersion(History *history, Record previous) {
	auto data = Decode(previous);
	if (data.isEmpty() || data.value(u"timed"_q).toBool()) return;
	const auto edited = data.value(u"edited"_q).toInt();
	if (edited > 0) previous.date = edited;
	const auto versions = Database().versions(previous.key);
	if (!versions.empty() && SameContent(Decode(versions.back()), data)) {
		return;
	}
	if (Preferences().saveMedia && data.contains(u"mediaId"_q)) {
		data.insert(u"editFile"_q, QUuid::createUuid().toString(QUuid::WithoutBraces));
	}
	previous.payload = Encode(data);
	if (Database().edit(previous)) {
		PreserveEdit(history, previous.key, data);
	}
}

void ScheduleFlush() {
	static auto scheduled = false;
	if (!scheduled) {
		scheduled = true;
		QTimer::singleShot(120, [] {
			scheduled = false;
			Database().flush();
		});
	}
}

void Promote(Main::Session *session, const Record &row, bool found) {
	const auto data = Decode(row);
	if (!found && !data.value(u"timed"_q).toBool() && !Expired(data)) {
		ChangedMessage(session->data().history(PeerId(uint64(row.key.peer))), MsgId(row.key.message), false);
	}
	if (!Preferences().saveDeleted || data.value(u"timed"_q).toBool()
		|| ChatFlag(session->data().peer(PeerId(uint64(row.key.peer))), "disabled")
		|| (!Preferences().saveExpired && Expired(data))
		|| (!Preferences().saveBots && data.value(u"bot"_q).toBool())
		|| SaveDeletion(row, data, found)) {
		Database().discard(row.key);
	}
}

} // namespace

bool ChatFlag(PeerData *peer, const char *key) {
	return Option("history_chats").toObject().value(ExceptionKey(peer))
		.toObject().value(QLatin1String(key)).toBool();
}

bool Live(HistoryItem *item) {
	return item->isRegular()
		&& IsServerMsgId(item->id)
		&& item->date() > 0
		&& !item->Has<HistoryServiceClearHistory>()
		&& !item->isEphemeral();
}

Store &Database() {
	static auto db = Store((Directory() + u"memo.db"_q).toStdString(),
		[](const std::string &message) {
			LOG(("Memo: %1").arg(QString::fromStdString(message)));
		});
	return db;
}

Key Identity(History *history, MsgId id) {
	return {
		Id(history->session().uniqueId()),
		Id(history->peer->id.value),
		Id(id.bare),
	};
}

QJsonObject Decode(const Record &row) {
	return QJsonDocument::fromJson(
		QByteArray::fromStdString(row.payload)).object();
}

static void SaveComment(Key post, HistoryItem *item, std::vector<Record> *page = nullptr) {
	if (item->isService() || item->ttlDestroyAt()) return;
	const auto body = item->originalText().text;
	auto record = Record{ Identity(item->history(), item->id), item->date(), Encode({
		{ u"name"_q, item->from()->name() },
		{ u"text"_q, body.isEmpty() ? item->notificationText().text : body },
	}) };
	if (page) page->push_back(std::move(record));
	else Database().saveComment(post, record);
}

// Called when the comments button first becomes visible. Only fetch one page,
// never issue a read receipt, and space requests out when scrolling a feed.
void PrefetchComments(HistoryItem *post) {
	if (!Preferences().saveDeleted || !post->isPost() || !post->repliesAreComments()
			|| !post->repliesCount() || !Live(post) || ChatFlag(post->history()->peer, "disabled")) return;
	const auto key = Identity(post->history(), post->id);
	static auto recent = std::map<Key, crl::time>();
	static crl::time next = 0;
	const auto now = crl::now();
	if (recent.contains(key) && recent.at(key) > now) return;
	if (next > now + 12000) return;
	if (recent.size() >= 512) recent.erase(recent.begin());
	recent[key] = now + 300000;
	next = std::max(next, now) + 1200;
	const auto session = base::make_weak(&post->history()->session());
	const auto full = post->fullId();
	const auto group = peerFromChannel(post->Get<HistoryMessageViews>()->commentsMegagroupId);
	QTimer::singleShot(int(next - now), [=] {
		if (!session || QGuiApplication::applicationState() != Qt::ApplicationActive
				|| !Preferences().saveDeleted) {
			recent.erase(key);
			return;
		}
		const auto item = session->data().message(full);
		if (!item || !Live(item) || ChatFlag(item->history()->peer, "disabled")
				|| ChatFlag(session->data().peer(group), "disabled")) return;
		session->api().request(MTPmessages_GetDiscussionMessage(
			item->history()->peer->input(), MTP_int(full.msg)
		)).done([=](const MTPmessages_DiscussionMessage &result) {
			if (!session || !Preferences().saveDeleted || QGuiApplication::applicationState() != Qt::ApplicationActive) return;
			const auto &data = result.c_messages_discussionMessage();
			auto &owner = session->data();
			owner.processUsers(data.vusers());
			owner.processChats(data.vchats());
			const auto &list = data.vmessages().v;
			if (list.empty() || PeerFromMessage(list.back()) != group) return;
			const auto root = IdFromMessage(list.back());
			const auto peer = owner.peer(group);
			if (!root || ChatFlag(peer, "disabled")) return;
			session->api().request(MTPmessages_GetReplies(peer->input(),
				MTP_int(root), MTP_int(0), MTP_int(0), MTP_int(0), MTP_int(100),
				MTP_int(0), MTP_int(0), MTP_long(0)
			)).done([=](const MTPmessages_Messages &page) {
				if (!session || !Preferences().saveDeleted) return;
				auto &owner = session->data();
				if (ChatFlag(owner.peer(full.peer), "disabled") || ChatFlag(owner.peer(group), "disabled")) return;
				page.match([](const MTPDmessages_messagesNotModified &) {}, [&](const auto &part) {
					owner.processUsers(part.vusers());
					owner.processChats(part.vchats());
					auto rows = std::vector<Record>();
					rows.reserve(part.vmessages().v.size());
					for (const auto &m : part.vmessages().v) {
						if (PeerFromMessage(m) != group || !IsServerMsgId(IdFromMessage(m))) continue;
						const auto comment = owner.addNewMessage(m, MessageFlags(), NewMessageType::Existing);
						if (comment && comment->inThread(root) && comment->id != root && Eligible(comment)
								&& (!comment->media() || !comment->media()->ttlSeconds())) {
							SaveComment(key, comment, &rows);
						}
					}
					Database().saveComments(key, rows);
				});
			}).send();
		}).send();
	});
}

void Remember(HistoryItem *item, bool initial) {
	Invalidate(item);
	if (!Live(item)) {
		return;
	}
	const auto key = Identity(item->history(), item->id);
	if (Database().restore(key)) {
		Revive(item);
		EraseMedia(key);
	}
	if ((!Preferences().saveDeleted && !Preferences().saveEdits) || !Eligible(item)) {
		return;
	}
	if (const auto media = item->media(); media && media->ttlSeconds()) {
		return;
	}
	const auto row = Serialize(item, item->date());
	if (initial && Preferences().saveEdits && item->Has<HistoryMessageEdited>()) {
		const auto current = Decode(row);
		for (auto previous : Database().cached(row.key, row.key.message)) {
			const auto old = Decode(previous);
			const auto edited = old.value(u"edited"_q).toInt();
			if (current.value(u"edited"_q).toInt() >= edited && !SameContent(old, current)) {
				SaveVersion(item->history(), std::move(previous));
			}
		}
	}
	if (Preferences().saveDeleted && item->history()->peer->isMegagroup()
			&& !item->ttlDestroyAt() && !item->isService() && item->replyToTop()) {
		const auto root = item->history()->owner().message(item->history()->peer->id, item->replyToTop());
		const auto forwarded = root && root->isDiscussionPost() ? root->Get<HistoryMessageForwarded>() : nullptr;
		if (forwarded && forwarded->savedFromPeer && forwarded->savedFromMsgId
				&& !ChatFlag(forwarded->savedFromPeer, "disabled")
				&& !ChatFlag(item->history()->peer, "disabled")) {
			const auto post = Key{ key.account, Id(forwarded->savedFromPeer->id.value), Id(forwarded->savedFromMsgId.bare) };
			SaveComment(post, item);
		}
	}
	Database().cache(row);
	ScheduleFlush();
}

void BeforeEdit(HistoryItem *item, const HistoryMessageEdition &edition) {
	if ((!Preferences().saveEdits && !ChatFlag(item->history()->peer, "notify_edited")) || !Eligible(item)
		|| (edition.editDate <= 0 && !edition.savePreviousMedia)) {
		return;
	}
	const auto edited = item->Get<HistoryMessageEdited>();
	if (edited && edition.editDate > 0 && edition.editDate < edited->date) return;
	const auto media = item->media();
	const auto photo = media ? media->photo() : nullptr;
	const auto document = media ? media->document() : nullptr;
	auto changed = false;
	if (const auto next = edition.mtpMedia) {
		changed = next->match([&](const MTPDmessageMediaPhoto &data) {
			const auto value = data.vphoto();
			return value && value->type() == mtpc_photo
				&& (!photo || value->c_photo().vid().v != photo->id);
		}, [&](const MTPDmessageMediaDocument &data) {
			const auto value = data.vdocument();
			return value && value->type() == mtpc_document
				&& (!document || value->c_document().vid().v != document->id);
		}, [&](const auto &) { return false; });
	}
	if (changed || item->originalText() != edition.textWithEntities) {
		if (!item->out() && !Reconciliation::active()) ChangedMessage(item->history(), item->id, true);
		if (Preferences().saveEdits) SaveVersion(item->history(), Serialize(item, item->date()));
	}
}

void Forget(HistoryItem *item) {
	if (item->isRegular()) {
		Database().discard(Identity(item->history(), item->id));
	}
}

static void CaptureDeletion(HistoryItem *item, bool expired, bool own) {
	Copies::BeforeRemoval(item);
	if (!own && !expired && !Reconciliation::active() && Live(item)) Removing(item);
	if (!Preferences().saveDeleted || !Eligible(item) || ChatFlag(item->history()->peer, "disabled")) {
		Forget(item);
		return;
	}
	const auto row = Record{ Identity(item->history(), item->id), item->date(), {} };
	auto data = Snapshot(item);
	const auto found = !own && Reconciliation::active();
	if (found) {
		const auto cached = Database().cached(row.key, row.key.message);
		if (!cached.empty()) {
			data.insert(u"lastSeenAt"_q, Decode(cached.front()).value(u"lastSeenAt"_q));
		}
	}
	if (data.value(u"timed"_q).toBool() || (!Preferences().saveExpired && (expired || Expired(data)))) {
		Forget(item);
	} else if (SaveDeletion(row, data, found, own)) {
		PreserveMedia(item, row.key);
		Refresh(item->history(), item->id);
		Database().discard(row.key);
	}
}

void Capture(HistoryItem *item, bool expired) {
	CaptureDeletion(item, expired, false);
}

void CaptureAll(const Items &items, bool expired) {
	for (const auto &item : items) {
		Capture(item, expired);
	}
}

void OwnRemoval(const Items &items, bool revoke) {
	for (const auto &item : items) {
		if (revoke) {
			CaptureDeletion(item, false, true);
		} else {
			Forget(item);
		}
	}
}

void RemoteClear(History *history, MsgId through) {
	Copies::Partial(history, through.bare);
	if (!history || !history->peer->isUser() || !IsServerMsgId(through)
		|| !Preferences().saveDeleted || ChatFlag(history->peer, "disabled")) return;
	const auto rows = Database().cached(Identity(history, 1), through.bare);
	auto marked = false;
	for (auto i = rows.rbegin(); i != rows.rend(); ++i) {
		auto data = Decode(*i);
		if (data.isEmpty() || data.value(u"timed"_q).toBool()
			|| (!Preferences().saveExpired && Expired(data))
			|| (!Preferences().saveBots && data.value(u"bot"_q).toBool())) {
			Database().discard(i->key);
			continue;
		}
		if (!marked) data.insert(u"clearedAt"_q, int(base::unixtime::now()));
		if (!SaveDeletion(*i, data, Reconciliation::active())) continue;
		if (!Reconciliation::active()) ChangedMessage(history, MsgId(i->key.message), false);
		marked = true;
		if (const auto item = history->owner().message(history->peer->id, MsgId(i->key.message))) {
			PreserveMedia(item, i->key);
		}
		Database().discard(i->key);
	}
	if (marked) Refresh(history, through);
}

void ClearCache(History *history, TimeId from, TimeId till) {
	Database().discardDates(Identity(history, 0), from, till);
}

void ReconcileHeld(History *history, const QVector<MTPint> &ids) {
	const auto guard = Reconciliation();
	history->owner().processMessagesDeleted(history->peer->id, ids);
}

void Missing(Main::Session *session, PeerId peer, const QVector<MTPint> &ids) {
	Copies::Deleted(session, peer, ids);
	for (const auto &id : ids) {
		const auto key = Key{ Id(session->uniqueId()), Id(peer.value), id.v };
		if (peer) {
			for (const auto &row : Database().cached(key, id.v)) {
				Promote(session, row, Reconciliation::active());
			}
		} else {
			for (const auto &row : Database().byMessage(key.account, id.v)) {
				if (!peerIsChannel(PeerId(uint64(row.key.peer)))) {
					Promote(session, row, Reconciliation::active());
				}
			}
		}
	}
}

void ReconcileLegacy(
		History *history,
		const QVector<MTPMessage> &messages,
		int count,
		const MTPmessages_Messages &result) {
	if (!history || !Preferences().saveDeleted) {
		return;
	}
	auto ids = std::vector<MsgId>();
	for (const auto &message : messages) {
		if (message.type() != mtpc_messageEmpty) {
			ids.push_back(IdFromMessage(message));
		}
	}
	if (count == int(ids.size())) {
		Reconcile(history, ids, MsgRange(0, ServerMaxMsgId), result);
	} else if (!ids.empty()) {
		Reconcile(history, ids, MsgRange(ranges::min(ids), ranges::max(ids)), result);
	}
}

void Reconcile(
		History *history,
		const std::vector<MsgId> &ids,
		std::optional<MsgRange> range,
		const MTPmessages_Messages &result) {
	if (!Preferences().saveDeleted || history->peer->migrateTo() || result.match(
			[](const MTPDmessages_messagesNotModified &) { return true; },
			[](const MTPDmessages_messages &) { return false; },
			[](const auto &data) { return data.is_inexact(); })) {
		return;
	}
	const auto count = result.match(
		[](const MTPDmessages_messagesNotModified &) { return -1; },
		[](const MTPDmessages_messages &data) { return int(data.vmessages().v.size()); },
		[](const auto &data) { return int(data.vcount().v); });
	if (count == int(ids.size())) {
		range = MsgRange(0, ServerMaxMsgId);
	} else if (!range) {
		return;
	} else if (!range->from && range->till != ServerMaxMsgId && !ids.empty()) {
		range->from = ranges::min(ids);
	}
	const auto first = Identity(history, range->from);
	for (const auto &row : Database().cached(first, range->till.bare)) {
		if (ranges::contains(ids, MsgId(row.key.message))) {
			auto data = Decode(row);
			if (!data.isEmpty()) {
				data.insert(u"lastSeenAt"_q, int(base::unixtime::now()));
				data.insert(u"run"_q, RunId());
				Database().cache({ row.key, row.date, Encode(data) });
				ScheduleFlush();
			}
			continue;
		}
		const auto snapshot = Decode(row);
		if (!snapshot.isEmpty()
			&& !snapshot.value(u"service"_q).toBool()
			&& snapshot.value(u"run"_q).toString() != RunId()
			&& !history->owner().message(history->peer->id, MsgId(row.key.message))) {
			Promote(&history->session(), row, true);
		}
	}
}

} // namespace Memo
