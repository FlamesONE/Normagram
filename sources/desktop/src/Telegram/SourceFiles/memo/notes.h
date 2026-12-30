#pragma once

#include "memo/store.h"

class HistoryItem;
namespace Window { class SessionController; }

namespace Memo {

QString LocalNote(Key key);
bool HasNote(HistoryItem *item);
void Notes(Window::SessionController *controller);
inline rpl::event_stream<> ReminderChanges;
bool HasReminders(Id account);
void CheckReminders(Window::SessionController *controller);

} // namespace Memo
