#pragma once

#include "memo/delivery.h"
#include "data/data_msg_id.h"
#include "memo/preferences.h"

namespace Data { class Thread; }
class PeerData;
class History;
class HistoryItem;
namespace Main { class Session; }
namespace Api { struct SendOptions; }
namespace Media::View { struct OpenRequest; }

namespace Memo {

[[nodiscard]] Ghost Mode(Main::Session *session);
[[nodiscard]] bool HideRead(Main::Session *session, PeerData *peer = nullptr);
[[nodiscard]] bool HideTyping(Main::Session *session, PeerData *peer = nullptr);
[[nodiscard]] bool HideStory(Main::Session *session);
[[nodiscard]] bool HideOnline(Main::Session *session);
[[nodiscard]] bool Silent(Main::Session *session);
[[nodiscard]] rpl::producer<QString> ToggleText(Main::Session *session = nullptr);
void Toggle(Main::Session *session = nullptr);
bool ScheduleRejected(const QString &error);
void ConfigureSend(History *history, Api::SendOptions &options);
void StoreStory(Main::Session *session, FullStoryId id);
StoryId StoryTill(Main::Session *session, PeerId peer, StoryId server);
bool ReassertOnline(Main::Session *session);
void AfterOnline(Main::Session *session, bool online);
QString ExceptionKey(PeerData *peer);
void AfterAction(Main::Session *session, FullMsgId id, bool poll);
void AfterSend(HistoryItem *item);
Fn<void()> ManualRead(Data::Thread *thread);
void ReadServer(History *history, MsgId till, MsgId topic = 0);
[[nodiscard]] QString ReadLabel();
void RememberRead(History *history, MsgId till, MsgId topic = 0);
void RestoreRead(History *history, MsgId top);
void RestoreTopic(History *history, MsgId topic, MsgId &till, std::optional<int> &count);
bool AskStory(Media::View::OpenRequest &request);

} // namespace Memo
