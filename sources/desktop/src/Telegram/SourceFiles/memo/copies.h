#pragma once

class History;
class HistoryItem;
class PeerData;
namespace Main { class Session; }
namespace Window { class SessionController; }

namespace Memo::Copies {

QString Label();
bool Default();
void Begin(PeerData *peer, Fn<void()> remove = nullptr, bool revoke = false, bool clear = false);
void BeforeRemoval(HistoryItem *item);
void Deleted(Main::Session *session, PeerId peer, const QVector<MTPint> &ids);
void Library(Window::SessionController *controller);
void Resume(Main::Session *session);
void Partial(History *history, int through);

} // namespace Memo::Copies
