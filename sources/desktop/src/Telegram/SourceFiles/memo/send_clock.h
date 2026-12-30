#pragma once

#include "api/api_common.h"
#include "memo/ghost.h"
#include "memo/strings.h"
#include "styles/style_menu_icons.h"
#include "ui/controls/send_button.h"
#include <QtWidgets/QLabel>

namespace Memo {

inline void SendClock(Ui::SendButton *button, History *history) {
	const auto name = u"memoClock"_q;
	auto badge = button->findChild<QLabel*>(name);
	auto options = Api::SendOptions();
	if (history && button->type() == Ui::SendButton::Type::Send) ConfigureSend(history, options);
	if (!options.automaticSchedule) {
		if (badge) {
			badge->hide();
			button->setToolTip({});
		}
		return;
	}
	if (!badge) {
		badge = new QLabel(button);
		badge->setObjectName(name);
		badge->setAttribute(Qt::WA_TransparentForMouseEvents);
		const auto side = style::ConvertScale(16);
		badge->setFixedSize(side, side);
		badge->setScaledContents(true);
		badge->setPixmap(QPixmap::fromImage(st::menuIconTimer.instance(st::windowActiveTextFg->c)));
	}
	badge->show();
	badge->raise();
	button->setToolTip(Text("g_send").arg(30));
}

} // namespace Memo
