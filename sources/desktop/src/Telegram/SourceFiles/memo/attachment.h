#pragma once

#include "memo/store.h"

class HistoryItem;
class QJsonObject;

namespace Memo {

class Attachment final {
public:
	static void Forward(HistoryItem *item, const QJsonObject &data);
	static void Restore(HistoryItem *item, Key key, const QJsonObject &data, QString file = {});

private:
	static void Ready(HistoryItem *item, const QJsonObject &data);

};

void MediaReady(const QString &path);

} // namespace Memo
