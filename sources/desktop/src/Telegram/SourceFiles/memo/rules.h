#pragma once

#include "memo/preferences.h"
#include "data/data_peer_id.h"

class DocumentData;
class HistoryItem;
namespace Ui { class PopupMenu; }
namespace Data { class ChatFilter; }
namespace Window { class SessionController; }

namespace Memo {

std::vector<Data::ChatFilter> VisibleFolders(const std::vector<Data::ChatFilter> &list);
void EditRule(Filter filter, QString initial);
void ManageRules(Window::SessionController *controller);
void ManageBans(Window::SessionController *controller);
void RuleActions(Ui::PopupMenu *menu, HistoryItem *item, const QString &action);
bool Hidden(HistoryItem *item);
void Invalidate(const HistoryItem *item);
void RefreshFilters();
[[nodiscard]] rpl::producer<> LayoutChanges();
void RefreshLayout();
QString PeerSuffix(PeerId peer);
bool ConfirmDocument(DocumentData *document);
void ConfirmSend(Fn<void()> send);
void ConfirmSend(DocumentData *document, Fn<void()> send);
void StickerActions(Ui::PopupMenu *menu, DocumentData *document, Fn<void()> changed);

} // namespace Memo
