#pragma once

namespace Memo {
#ifdef Q_OS_MACOS
bool PrepareClient();
void CheckForUpdates();
int ClientId();
const char *ClientHash();
#else
inline int ClientId() { return ApiId; }
inline const char *ClientHash() { return ApiHash; }
#endif
} // namespace Memo
