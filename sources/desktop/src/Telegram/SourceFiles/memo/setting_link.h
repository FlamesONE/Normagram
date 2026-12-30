#pragma once

class QUrl;
namespace Window { class SessionController; }
namespace Memo {
bool OpenSetting(Window::SessionController *controller, const QUrl &url);
} // namespace Memo
