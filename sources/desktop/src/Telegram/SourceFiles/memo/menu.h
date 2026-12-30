#pragma once

#include "data/data_types.h"
#include "memo/store.h"
#include "ui/click_handler.h"

namespace Window { class SessionController; }
class HistoryItem;
class QJsonObject;
namespace Ui {
class PopupMenu;
} // namespace Ui

namespace Memo {

[[nodiscard]] QString DeletionTooltip(const QJsonObject &data, qint64 sent);
void ShowVersions(HistoryItem *item);
void ShowVersions(Key key, HistoryItem *live);
ClickHandlerPtr VersionsLink(HistoryItem *item);
void ShowDetails(HistoryItem *item);
QString SavedFile(HistoryItem *item);
void SnapshotAction(Ui::PopupMenu *menu, Window::SessionController *c, MessageIdsList ids);
bool ExclusiveMenu(HistoryItem *item);
[[nodiscard]] bool AddActions(Ui::PopupMenu *menu, HistoryItem *item, Window::SessionController *controller);

} // namespace Memo
