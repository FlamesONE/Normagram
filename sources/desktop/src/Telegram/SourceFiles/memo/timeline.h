#pragma once

#include "ui/click_handler.h"
#include "memo/archive.h"

namespace Data {
struct MessagesSlice;
} // namespace Data

namespace Memo {

[[nodiscard]] MsgId Original(const HistoryItem *item);
[[nodiscard]] QString DeletionTooltip(const HistoryItem *item);
[[nodiscard]] QString DeletedTime(const HistoryItem *item);
[[nodiscard]] bool Marked(const HistoryItem *item);
[[nodiscard]] bool Dimmed(const HistoryItem *item);
bool Before(History *history, MsgId left, HistoryItem *right);
[[nodiscard]] MsgId Topic(const HistoryItem *item);
[[nodiscard]] Items ThreadItems(History *history, const Data::MessagesSlice &slice);
[[nodiscard]] HistoryItem *ScrollTarget(History *history, MsgId id);
[[nodiscard]] HistoryItem *SearchTarget(History *history, MsgId id);
void ClearVisible(Id account);
[[nodiscard]] HistoryItem *ReplyTarget(HistoryItem *holder, PeerId peer, MsgId id);
void RestoreReply(HistoryItem *holder, HistoryItem *removed);
void Detach(const HistoryItem *item);
TextWithEntities ArchivedText(const HistoryItem *item);
[[nodiscard]] QImage TrashIcon(int size);
void Revive(HistoryItem *item);
void Refresh(History *history, MsgId id);
void FoldRuns(History *history, bool enabled);
[[nodiscard]] int FoldCount(const HistoryItem *item);
[[nodiscard]] QString FoldLabel(int count);
[[nodiscard]] ClickHandlerPtr FoldLink(const HistoryItem *item);
[[nodiscard]] HistoryItem *Preview(History *history, HistoryItem *live);
void RestoreBlocks(History *history);
void Merge(History *history, const Data::MessagesSlice &slice, Items &items);

} // namespace Memo
