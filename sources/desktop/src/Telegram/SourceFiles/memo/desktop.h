#pragma once
#include "memo/options.h"

namespace Window { class SessionController; }
namespace Memo {
inline int BubbleWidth(int standard) {
	const auto width = Option("bubble_width").toInt(430);
	return (width == 430) ? standard : style::ConvertScale(width);
}
bool LessMotion();
bool LessTransparency();
void Stream(bool enabled);
void OfferStream();
void QuickLook(QString path);
void BindDesktop(Window::SessionController *c);
void JumpBox(Window::SessionController *c);
void ToggleStream();
void RecentChats(Fn<void(QString, Fn<void()>)> add);
} // namespace Memo
