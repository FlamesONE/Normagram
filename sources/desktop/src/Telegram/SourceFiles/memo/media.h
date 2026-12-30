#pragma once

#include "memo/store.h"

class HistoryItem;
class History;
class QJsonObject;

namespace Memo {

[[nodiscard]] QString MediaPath(Key key);
void PreserveAt(HistoryItem *item, const QString &path, bool independent);
void PreserveMedia(HistoryItem *item, Key key);
QString EditPath(Key key, const QString &token);
void PreserveEdit(History *history, Key key, const QJsonObject &data);
void EraseMedia(Key key, bool edits = false);
void AccountMedia(Id account, bool clear, Fn<void(qint64)> done);

} // namespace Memo
