#pragma once

#include "ui/text/text_entity.h"
#include "memo/store.h"

class History;
class HistoryItem;

namespace Memo {

HistoryItem *MakeCopy(History *history, const Record &row, const QString &path);
struct CopyContent {
	TextWithEntities body;
	QString text;
	QString path;
	QString title;
};

const CopyContent *LookupCopy(const HistoryItem *item);
bool IsCopy(const HistoryItem *item);

} // namespace Memo
