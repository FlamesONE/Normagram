#pragma once

class History;
class HistoryItem;
class UserData;
namespace Memo {

bool Beacon(HistoryItem *item);
void Online(UserData *user);
void ChangedMessage(History *history, MsgId id, bool edited);
void Removing(HistoryItem *item);
Fn<void()> KeepDelivered(HistoryItem *item);

} // namespace Memo
