#pragma once

#include "data/data_msg_id.h"
#include "memo/store.h"

namespace Main { class Session; }

class PeerData;
class History;
class HistoryItem;
struct HistoryMessageEdition;
class QJsonObject;

namespace Memo {

[[nodiscard]] Store &Database();
[[nodiscard]] Key Identity(History *history, MsgId id);
[[nodiscard]] QJsonObject Snapshot(HistoryItem *item);
[[nodiscard]] QJsonObject Decode(const Record &row);
[[nodiscard]] bool ChatFlag(PeerData *peer, const char *key);
bool Live(HistoryItem *item);
void PrefetchComments(HistoryItem *post);
void Remember(HistoryItem *item, bool initial = false);
void BeforeEdit(HistoryItem *item, const HistoryMessageEdition &edition);
void Capture(HistoryItem *item, bool expired = false);
using Items = std::vector<not_null<HistoryItem*>>;
void ReconcileHeld(History *history, const QVector<MTPint> &ids);
void Missing(Main::Session *session, PeerId peer, const QVector<MTPint> &ids);
void CaptureAll(const Items &items, bool expired = false);
void OwnRemoval(const Items &items, bool revoke);
void RemoteClear(History *history, MsgId through);
void ClearCache(History *history, TimeId from = 0, TimeId till = INT_MAX);
void ReconcileLegacy(
	History *history,
	const QVector<MTPMessage> &messages,
	int count,
	const MTPmessages_Messages &result);
void Reconcile(
	History *history,
	const std::vector<MsgId> &ids,
	std::optional<MsgRange> range,
	const MTPmessages_Messages &result);

} // namespace Memo
