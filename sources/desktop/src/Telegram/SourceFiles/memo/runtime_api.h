#pragma once

class QAction;

namespace Memo {
#ifdef Q_OS_MACOS
bool PrepareClient();
void CheckForUpdates();
void BindUpdateAction(QAction *action);
int ClientId();
const char *ClientHash();
#else
inline int ClientId() { return ApiId; }
inline const char *ClientHash() { return ApiHash; }
#endif
} // namespace Memo
