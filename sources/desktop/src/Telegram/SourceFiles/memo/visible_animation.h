#pragma once

#include "base/event_filter.h"
#include "ui/effects/animations.h"

namespace Memo {

inline void AnimateWhileShown(QWidget *widget, Ui::Animations::Basic &animation) {
	const auto window = widget->window();
	const auto sync = [=, &animation] {
		if (window->isVisible() && !window->isMinimized()) {
			if (!animation.animating()) animation.start();
		} else {
			animation.stop();
		}
	};
	base::install_event_filter(widget, window, [=](not_null<QEvent*> event) {
		if (event->type() == QEvent::WindowStateChange
			|| event->type() == QEvent::Show
			|| event->type() == QEvent::Hide) {
			sync();
		}
		return base::EventFilterResult::Continue;
	});
	sync();
}

} // namespace Memo
