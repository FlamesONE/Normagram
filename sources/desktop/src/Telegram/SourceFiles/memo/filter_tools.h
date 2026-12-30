#pragma once
#include "ui/click_handler.h"

class HistoryItem;
namespace Ui { class PopupMenu; }
namespace Memo {
void QuickRule(Ui::PopupMenu *menu, HistoryItem *item, QString text);
int FilterCount(HistoryItem *item);
ClickHandlerPtr RevealLink(HistoryItem *item);
} // namespace Memo
