#include "memo/filter_tools.h"
#include "memo/copy_items.h"
#include "memo/author.h"
#include "memo/once.h"
#include "history/view/history_view_element.h"
#include "QtCore/QFileInfo"
#include "memo/menu.h"
#include "memo/rules.h"
#include "memo/strings.h"
#include "memo/media.h"
#include "memo/attachment.h"
#include "memo/timeline.h"

#include "data/data_messages.h"
#include "data/data_user.h"
#include "data/stickers/data_custom_emoji.h"
#include "data/data_peer.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "history/history_item_components.h"
#include "lang/lang_instance.h"
#include "main/main_session.h"
#include "memo/preferences.h"

#include <QtGui/QPainter>
#include "ui/style/style_core.h"
#include <map>
#include <set>
#include <QtCore/QLocale>
#include <QtCore/QJsonArray>
#include <QtCore/QJsonObject>

namespace Memo {
namespace {

struct Source {
	MsgId id;
	MsgId topic;
	HistoryItem *local = nullptr;
	QString path;
	TextWithEntities body;
	QString deletionTooltip;
	QString deletedTime;
	bool retained = false;
	int fold = 0;
	bool expanded = false;
	ClickHandlerPtr link;
};

std::map<const HistoryItem*, Source> Originals;
std::map<const HistoryItem*, CopyContent> CopyItems;

TextWithEntities Caption(const QJsonObject &data) {
	auto result = TextWithEntities{ .text = data.value(u"text"_q).toString() };
	for (const auto &value : data.value(u"entities"_q).toArray()) {
		const auto fields = value.toArray();
		if (fields.size() != 4
			|| fields[0].toInt() <= 0
			|| fields[0].toInt() > int(EntityType::FormattedDate)) {
			continue;
		}
		const auto entity = EntityInText(
			EntityType(fields[0].toInt()),
			fields[1].toInt(),
			fields[2].toInt(),
			fields[3].toString());
		if (entity.validForText(result.text.size())) {
			result.entities.push_back(entity);
		}
	}
	return result;
}

TextWithEntities Body(const QJsonObject &data) {
	auto result = Caption(data);
	const auto line = [&](const QString &text) {
		if (!text.isEmpty() && text != result.text) {
			if (!result.text.isEmpty()) {
				result.append(u"\n"_q);
			}
			result.append(text);
		}
	};
	if (const auto cleared = data.value(u"clearedAt"_q).toInteger(); cleared > 0) {
		const auto when = QDateTime::fromSecsSinceEpoch(cleared);
		const auto locale = QLocale(Lang::GetInstance().id());
		line(Text("arc_chat_cleared").arg(locale.toString(when, u"d MMMM HH:mm"_q)));
	}
	line(data.value(u"viaFallback"_q).toString());
	line(data.value(u"preview"_q).toString());
	for (const auto &row : data.value(u"buttons"_q).toArray()) {
		line(u"〔 %1 〕"_q.arg(row.toString()));
	}
	for (const auto &entry : data.value(u"reactions"_q).toArray()) {
		const auto reaction = entry.toObject();
		const auto custom = reaction.value(u"customId"_q).toString().toULongLong();
		const auto emoji = reaction.value(u"emoji"_q).toString();
		if (custom || !emoji.isEmpty()) {
			result.append(result.text.isEmpty() ? QString() : u"  "_q);
			if (custom) {
				result.append(Data::SingleCustomEmoji(DocumentId(custom)));
			} else {
				result.append(emoji);
			}
			result.append(u" %1"_q.arg(reaction.value(u"count"_q).toInt()));
		}
	}
	return result;
}

TextWithEntities Fallback(const QJsonObject &data) {
	auto result = Body(data);
	auto lines = QStringList();
	auto media = QStringList();
	for (const auto key : { u"kind"_q, u"filename"_q }) {
		const auto part = data.value(key).toString();
		if (!part.isEmpty() && !result.text.contains(part)
			&& !data.contains(u"preview"_q)) {
			media.push_back(part);
		}
	}
	if (const auto bytes = data.value(u"bytes"_q).toString().toLongLong()) {
		media.push_back(QLocale().formattedDataSize(bytes));
	}
	if (data.value(u"missingFile"_q).toBool()) media.push_back(Text("file_missing"));
	if (!media.isEmpty()) {
		lines.push_back(media.join(u" · "_q));
	}
	if (lines.isEmpty() && result.text.isEmpty()) {
		lines.push_back(Text("message"));
	}
	if (!lines.isEmpty()) {
		if (!result.text.isEmpty()) {
			result.text += '\n';
		}
		result.text += lines.join('\n');
	}
	return result;
}

HistoryItem *Make(History *history, const Record &row, const QString *copy = nullptr) {
	static const auto changes = Changes() | rpl::on_next([] {
		auto histories = std::set<History*>();
		for (const auto &[item, source] : Originals) {
			histories.insert(item->history());
		}
		for (const auto history : histories) {
			FoldRuns(history, Enabled("collapse_deleted"));
			history->updateChatListEntry();
		}
	});
	auto data = Decode(row);
	if (copy) data.insert(u"copyReactions"_q, data.take(u"reactions"_q));
	const auto retained = data.contains(u"expiredAt"_q);
	const auto path = copy ? *copy : retained ? Once::Path(row.key) : MediaPath(row.key);
	if (data.contains(u"bytes"_q) && !QFileInfo::exists(path)) {
		data.insert(u"missingFile"_q, true);
	}
	const auto author = data.value(u"author"_q).toString().toULongLong();
	RestoreAuthor(history->owner(), PeerId(uint64(author)), data.value(u"name"_q).toString(),
		data.value(u"authorAccessHash"_q).toString().toULongLong());
	const auto topic = MsgId(data.value(u"topic"_q).toInt());
	const auto target = FullMsgId(
		PeerId(uint64(data.value(u"replyPeer"_q).toString().toULongLong())),
		MsgId(data.value(u"reply"_q).toInteger()));
	const auto reply = target && history->owner().message(target);
	if (!reply && target) {
		const auto quote = data.value(u"quote"_q).toString();
		const auto body = quote.isEmpty() ? data.value(u"replyText"_q).toString() : quote;
		if (!body.isEmpty()) {
			const auto prefix = u"▎ %1  %2\n"_q.arg(
				data.value(u"replyName"_q).toString(), body.left(256));
			auto entities = QJsonArray();
			for (const auto &value : data.value(u"entities"_q).toArray()) {
				auto fields = value.toArray();
				if (fields.size() == 4) {
					fields[1] = fields[1].toInt() + int(prefix.size());
					entities.append(fields);
				}
			}
			data.insert(u"entities"_q, entities);
			data.insert(u"text"_q, prefix + data.value(u"text"_q).toString());
		}
	}
	auto via = UserId(data.value(u"viaBotId"_q).toString().toULongLong());
	if (via && history->owner().user(via)->username().isEmpty()) {
		const auto name = data.value(u"viaBotName"_q).toString();
		if (!name.isEmpty()) {
			data.insert(u"viaFallback"_q, u"@"_q + name);
		}
		via = UserId();
	}
	const auto postAuthor = data.value(u"postAuthor"_q).toString();
	const auto item = history->makeMessage({
		.id = history->owner().nextLocalMessageId(),
		.flags = MessageFlag::Local
			| (copy ? MessageFlag::FakeHistoryItem : MessageFlag())
			| ((retained || (copy && data.value(u"restricted"_q).toBool())) ? MessageFlag::NoForwards : MessageFlag())
			| MessageFlag::HasFromId
			| (data.value(u"post"_q).toBool() ? MessageFlag::Post : MessageFlag())
			| (postAuthor.isEmpty() ? MessageFlag() : MessageFlag::HasPostAuthor)
			| (data.value(u"views"_q).toInt() > 0 ? MessageFlag::HasViews : MessageFlag())
			| (reply ? MessageFlag::HasReplyInfo : MessageFlag())
			| (data.value(u"out"_q).toBool() ? MessageFlag::Outgoing : MessageFlag()),
		.from = PeerId(uint64(author)),
		.replyTo = {
			.messageId = reply ? target : FullMsgId(),
			.quote = { .text = data.value(u"quote"_q).toString() },
			.topicRootId = topic,
		},
		.date = TimeId(row.date),
		.viaBotId = via,
		.postAuthor = postAuthor,
	}, Fallback(data), MTP_messageMediaEmpty());
	Attachment::Forward(item, data);
	const auto media = data.contains(u"bytes"_q);
	if (copy) {
		CopyItems.emplace(item.get(), CopyContent{ Body(data), data.value(u"text"_q).toString(), path, data.value(u"copyTitle"_q).toString() });
		if (!path.isEmpty()) Attachment::Restore(item, row.key, data, path);
		return item;
	}
	Originals.emplace(item.get(), Source{
		MsgId(row.key.message),
		topic,
		item.get(),
		media ? path : QString(),
		media ? Body(data) : TextWithEntities(),
		DeletionTooltip(data, row.date),
		data.value(u"deletedHow"_q).toString() == u"live" && data.value(u"deletedAt"_q).toInteger() > 0
			? QDateTime::fromSecsSinceEpoch(data.value(u"deletedAt"_q).toInteger()).toString(u"HH:mm"_q)
			: QString(),
		retained,
	});
	if (media) {
		Attachment::Restore(item, row.key, data);
	}
	return item;
}

Items Restore(History *history, MsgId first, MsgId last) {
	auto local = std::map<MsgId, HistoryItem*>();
	for (const auto &item : history->clientSideMessages()) {
		if (const auto id = Original(item)) {
			local.emplace(id, item.get());
		}
	}
	auto result = Items();
	auto retained = std::set<MsgId>();
	if (history->peer->isUser()) {
		if (const auto db = Once::Records()) {
			for (const auto &row : db->page(Identity(history, first), last.bare)) {
				const auto id = MsgId(row.key.message);
				const auto live = history->owner().message(history->peer->id, id);
				if ((live && live->media()) || !QFileInfo::exists(Once::Path(row.key))) continue;
				retained.insert(id);
				const auto i = local.find(id);
				result.push_back(i == local.end() ? Make(history, row) : i->second);
			}
		}
	}
	for (const auto &row : Database().page(Identity(history, first), last.bare)) {
		const auto id = MsgId(row.key.message);
		if (retained.contains(id)) continue;
		if (const auto live = history->owner().message(history->peer->id, id);
				live && Live(live)) {
			continue;
		}
		const auto i = local.find(id);
		result.push_back((i == local.end()) ? Make(history, row) : i->second);
	}
	return result;
}

} // namespace

QImage TrashIcon(int size) {
	const auto ratio = style::DevicePixelRatio();
	auto image = QImage(size * ratio, size * ratio, QImage::Format_ARGB32_Premultiplied);
	image.setDevicePixelRatio(ratio);
	image.fill(Qt::transparent);
	auto painter = QPainter(&image);
	painter.translate(0., size * 0.14);
	painter.scale(size / 22., size / 22.);
	painter.setRenderHint(QPainter::Antialiasing);
	painter.setPen(Qt::NoPen);
	painter.setBrush(Qt::white);
	painter.drawRoundedRect(QRectF(4, 6, 8, 9), 1.6, 1.6);
	painter.drawRoundedRect(QRectF(2, 3, 12, 2), 1, 1);
	painter.drawRoundedRect(QRectF(6, 1, 4, 3), 1, 1);
	return image;
}

void Attachment::Forward(HistoryItem *item, const QJsonObject &data) {
	auto counts = QVector<MTPReactionCount>();
	for (const auto &entry : data.value(u"copyReactions"_q).toArray()) {
		const auto reaction = entry.toObject();
		const auto emoji = reaction.value(u"emoji"_q).toString();
		const auto custom = reaction.value(u"customId"_q).toString().toULongLong();
		const auto count = reaction.value(u"count"_q).toInt();
		if ((!custom && emoji.isEmpty()) || count <= 0) continue;
		counts.push_back(MTP_reactionCount(MTP_flags(0), {}, custom
			? MTPReaction(MTP_reactionCustomEmoji(MTP_long(custom)))
			: MTPReaction(MTP_reactionEmoji(MTP_string(emoji))), MTP_int(count)));
	}
	if (!counts.empty()) {
		const auto reactions = MTPMessageReactions(MTP_messageReactions(
			MTP_flags(0), MTP_vector<MTPReactionCount>(counts), {}, {}));
		item->setReactions(&reactions);
	}
	item->_boostsApplied = data.value(u"boosts"_q).toInt();
	if (const auto rank = data.value(u"rank"_q).toString(); !rank.isEmpty()) {
		item->AddComponents(HistoryMessageFromRank::Bit());
		item->Get<HistoryMessageFromRank>()->rank = rank;
	}
	if (const auto edited = data.value(u"edited"_q).toInt()) {
		item->AddComponents(HistoryMessageEdited::Bit());
		item->Get<HistoryMessageEdited>()->date = edited;
	}
	if (const auto views = item->Get<HistoryMessageViews>(); views && data.value(u"views"_q).toInt() > 0) {
		views->views.count = data.value(u"views"_q).toInt();
	}
	if (const auto sign = item->Get<HistoryMessageSigned>()) {
		sign->isAnonymousRank = data.value(u"anonymousRank"_q).toBool();
	}
	if (!data.contains(u"forwardDate"_q)) {
		return;
	}
	item->AddComponents(HistoryMessageForwarded::Bit());
	const auto fwd = item->Get<HistoryMessageForwarded>();
	fwd->originalId = data.value(u"forwardId"_q).toInt();
	fwd->originalDate = data.value(u"forwardDate"_q).toInt();
	fwd->originalPostAuthor = data.value(u"signature"_q).toString();
	const auto peer = data.value(u"forwardPeer"_q).toString().toULongLong();
	const auto name = data.value(u"forwardName"_q).toString();
	if (peer) {
		fwd->originalSender = item->history()->owner().peer(PeerId(uint64(peer)));
	} else {
		fwd->originalHiddenSenderInfo = std::make_unique<HiddenSenderInfo>(name, false);
	}
}

HistoryItem *MakeCopy(History *history, const Record &row, const QString &path) {
	return Make(history, row, &path);
}

const CopyContent *LookupCopy(const HistoryItem *item) {
	const auto i = CopyItems.find(item);
	return i != CopyItems.end() ? &i->second : nullptr;
}

bool IsCopy(const HistoryItem *item) {
	return CopyItems.contains(item);
}

TextWithEntities ArchivedText(const HistoryItem *item) {
	if (const auto i = CopyItems.find(item); i != CopyItems.end()) return base::take(i->second.body);
	const auto i = Originals.find(item);
	return (i != Originals.end()) ? base::take(i->second.body) : TextWithEntities();
}

void MediaReady(const QString &path) {
	for (const auto &[item, source] : Originals) {
		if (source.path == path) {
			const auto key = Identity(item->history(), source.id);
			const auto rows = Database().page(key, key.message);
			if (!rows.empty()) {
				Attachment::Restore(source.local, key, Decode(rows.front()));
			}
			return;
		}
	}
}


MsgId Original(const HistoryItem *item) {
	const auto i = Originals.find(item);
	return (i != Originals.end()) ? i->second.id : MsgId();
}

MsgId Topic(const HistoryItem *item) {
	const auto i = Originals.find(item);
	return (i != Originals.end()) ? i->second.topic : MsgId();
}

Items ThreadItems(History *history, const Data::MessagesSlice &slice) {
	auto result = Items();
	for (const auto &item : history->clientSideMessages()) {
		if (!Original(item)) {
			result.push_back(item);
		}
	}
	Merge(history, slice, result);
	return result;
}

QString DeletionTooltip(const HistoryItem *item) {
	const auto i = Originals.find(item);
	return (i == Originals.end()) ? QString() : i->second.deletionTooltip;
}

QString DeletedTime(const HistoryItem *item) {
	const auto i = Originals.find(item);
	return i != Originals.end() && Enabled("show_deleted_time") && !i->second.deletedTime.isEmpty()
		? i->second.deletedTime + u" · "_q : QString();
}

bool Once::Retained(const HistoryItem *item) {
	const auto i = Originals.find(item);
	return i != Originals.end() && i->second.retained;
}

bool Once::Replaced(HistoryItem *item) {
	if (!IsServerMsgId(item->id) || !item->history()->peer->isUser() || item->media()) return false;
	const auto local = ScrollTarget(item->history(), item->id);
	return local && Retained(local) && local->media();
}

bool Marked(const HistoryItem *item) {
	return item->isLocal() && Original(item) && !Once::Retained(item) && Preferences().showDeletedLabel;
}

bool Dimmed(const HistoryItem *item) {
	return item->isLocal() && Original(item) && !Once::Retained(item) && Preferences().translucent;
}

bool Before(History *history, MsgId left, HistoryItem *right) {
	if (const auto id = Original(right)) {
		if (IsServerMsgId(left)) {
			return left < id;
		}
		if (const auto item = history->owner().message(history->peer->id, left)) {
			if (const auto other = Original(item)) {
				return other < id;
			}
		}
		return false;
	}
	return IsServerMsgId(left) || left < right->id;
}

HistoryItem *ScrollTarget(History *history, MsgId id) {
	if (!history || !IsServerMsgId(id)) {
		return nullptr;
	}
	for (const auto &local : history->clientSideMessages()) {
		if (Original(local) == id) {
			return local;
		}
	}
	return nullptr;
}

HistoryItem *ReplyTarget(HistoryItem *holder, PeerId peer, MsgId id) {
	const auto history = holder->history();
	if (peer != history->peer->id || !IsServerMsgId(id) || id == holder->id
		|| ChatFlag(history->peer, "hidden")) return nullptr;
	return SearchTarget(history, id);
}

HistoryItem *SearchTarget(History *history, MsgId id) {
	if (!IsServerMsgId(id) || ChatFlag(history->peer, "hidden")) return nullptr;
	if (const auto local = ScrollTarget(history, id)) {
		return Once::Retained(local) ? nullptr : local;
	}
	const auto rows = Database().page(Identity(history, id), id.bare);
	return rows.empty() ? nullptr : Make(history, rows.front());
}

void RestoreReply(HistoryItem *holder, HistoryItem *removed) {
	if (!IsServerMsgId(removed->id) || removed->history() != holder->history()) return;
	const auto session = &holder->history()->session();
	const auto full = holder->fullId();
	const auto id = removed->id;
	crl::on_main(session, [=] {
		if (const auto current = session->data().message(full)) {
			const auto reply = current->Get<HistoryMessageReply>();
			if (reply && reply->messageId() == id && !reply->resolvedMessage
				&& ReplyTarget(current, full.peer, id)) {
				reply->updateData(current, true);
			}
		}
	});
}

void ClearVisible(Id account) {
	auto rows = Items();
	for (const auto &[item, source] : Originals) {
		if (Id(item->history()->session().uniqueId()) == account) {
			rows.push_back(source.local);
		}
	}
	if (!rows.empty()) {
		rows.front()->history()->owner().notifyItemsAboutToBeDestroyed(rows);
		for (const auto row : rows) {
			row->destroy();
		}
	}
}

void Detach(const HistoryItem *item) {
	Invalidate(item);
	Originals.erase(item);
	CopyItems.erase(item);
}

void Revive(HistoryItem *item) {
	const auto session = &item->history()->session();
	const auto id = item->fullId();
	crl::on_main(session, [=] {
		const auto history = session->data().historyLoaded(id.peer);
		if (!history || !session->data().message(id)) {
			return;
		}
		auto remove = Items();
		for (const auto &local : history->clientSideMessages()) {
			if (Original(local) == id.msg) {
				remove.push_back(local);
			}
		}
		if (!remove.empty()) {
			session->data().notifyItemsAboutToBeDestroyed(remove);
			for (const auto &local : remove) {
				local->destroy();
			}
		}
	});
}

void Refresh(History *history, MsgId id) {
	const auto session = &history->session();
	const auto peer = history->peer->id;
	crl::on_main(session, [=] {
		if (const auto loaded = session->data().historyLoaded(peer)) {
			Restore(loaded, id, id);
			if (!loaded->isEmpty() || (loaded->loadedAtTop() && loaded->loadedAtBottom())) {
				loaded->checkLocalMessages();
			}
		}
	});
}

HistoryItem *Preview(History *history, HistoryItem *live) {
	if (!Enabled("deleted_in_preview") || ChatFlag(history->peer, "hidden")) return live;
	for (const auto &item : history->clientSideMessages()) {
		const auto id = Original(item);
		if (id && !Once::Retained(item) && (!live || item->date() > live->date()
			|| (item->date() == live->date() && id > (Original(live) ? Original(live) : live->id)))) {
			live = item;
		}
	}
	return live;
}

int FoldCount(const HistoryItem *item) {
	if (!item->isLocal()) return FilterCount(const_cast<HistoryItem*>(item));
	const auto i = Originals.find(item);
	return i == Originals.end() ? 0 : i->second.fold;
}

QString FoldLabel(int count) {
	return Text("arc_folded").arg(count);
}

ClickHandlerPtr FoldLink(const HistoryItem *item) {
	if (!item->isLocal()) return RevealLink(const_cast<HistoryItem*>(item));
	const auto i = Originals.find(item);
	return i == Originals.end() ? nullptr : i->second.link;
}

void FoldRuns(History *history, bool enabled) {
	auto run = Items();
	const auto finish = [&] {
		if (run.empty()) return;
		const auto fold = enabled && run.size() >= 5;
		for (const auto item : run) {
			auto &source = Originals.at(item.get());
			const auto count = !fold ? 0 : (item == run.front() ? int(run.size()) : -1);
			if (source.fold == count) continue;
			source.fold = count;
			source.link = nullptr;
			if (count > 0) {
				auto ids = std::vector<FullMsgId>();
				for (const auto member : run) ids.push_back(member->fullId());
				const auto session = &history->session();
				source.link = std::make_shared<LambdaClickHandler>(crl::guard(session, [=] {
					for (const auto id : ids) {
						const auto current = session->data().message(id);
						const auto i = Originals.find(current);
						if (i == Originals.end()) continue;
						i->second.expanded = true;
						i->second.fold = 0;
						i->second.link = nullptr;
						session->data().requestItemResize(current);
					}
				}));
			}
			history->owner().requestItemResize(item);
		}
		run.clear();
	};
	for (const auto &block : history->blocks) {
		for (const auto &view : block->messages) {
			const auto item = view->data();
			if (!Original(item) || Once::Retained(item) || Originals.at(item.get()).expanded) {
				finish();
				continue;
			}
			if (!run.empty() && Topic(run.back()) != Topic(item)) finish();
			run.push_back(item);
		}
	}
	finish();
}

void RestoreBlocks(History *history) {
	const auto first = history->loadedAtTop() ? MsgId(0) : history->minMsgId();
	const auto last = history->loadedAtBottom()
		? ServerMaxMsgId
		: history->maxMsgId();
	if ((first || history->loadedAtTop()) && last) {
		Restore(history, first, last);
	}
}

void Merge(History *history, const Data::MessagesSlice &slice, Items &items) {
	auto first = ServerMaxMsgId;
	auto last = MsgId();
	auto visible = std::set<MsgId>();
	for (const auto &id : slice.ids) {
		if (id.peer == history->peer->id && IsServerMsgId(id.msg)) {
			first = std::min(first, id.msg);
			last = std::max(last, id.msg);
			visible.emplace(id.msg);
		}
	}
	if (visible.empty() && (slice.skippedBefore != 0 || slice.skippedAfter != 0)) {
		return;
	}
	if (slice.skippedBefore == 0) {
		first = 0;
	}
	if (slice.skippedAfter == 0) {
		last = ServerMaxMsgId;
	}
	for (const auto &item : Restore(history, first, last)) {
		if (!visible.contains(Original(item))) {
			items.push_back(item);
		}
	}
}

} // namespace Memo
