#pragma once

#include "memo/store.h"

class HistoryItem;

namespace Memo::Once {

[[nodiscard]] bool ExcludeFromBackup(const QString &folder);
[[nodiscard]] Store *Records(bool create = false);
[[nodiscard]] QString Path(Key key);
[[nodiscard]] bool Retained(const HistoryItem *item);
[[nodiscard]] bool Replaced(HistoryItem *item);
void Opened(HistoryItem *item);
void Capture(HistoryItem *item, bool expired = false);
void Detach(const HistoryItem *item);
void Remove(Key key);

} // namespace Memo::Once
