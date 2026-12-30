#pragma once

class History;
class HistoryItem;
class PeerData;
namespace Window { class SessionController; }

namespace Memo {
bool PendingRead(History *history);
bool Locked(PeerData *peer);
bool ProtectedSource(const HistoryItem *item);
bool GuardChat(Window::SessionController *c, PeerData *peer, Fn<void()> open);
void Person(Window::SessionController *c, PeerData *peer);
void Drafts(Window::SessionController *c);
bool Unanswered(HistoryItem *item);
} // namespace Memo
