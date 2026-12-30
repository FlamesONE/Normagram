#pragma once

#include "settings/settings_type.h"

class PeerData;
namespace Ui { class RpWidget; }
namespace Ui::Menu { struct MenuCallback; }
namespace Window { class SessionController; }

namespace Memo {

[[nodiscard]] ::Settings::Type PanelId();
void OpenArchive(Window::SessionController *controller, qint64 peer = 0, QString query = {});
void ArchiveSearch(Ui::RpWidget *parent, Window::SessionController *controller, PeerData *peer, int height);
void ArchiveAction(
	Window::SessionController *controller,
	PeerData *peer,
	const Ui::Menu::MenuCallback &add);

} // namespace Memo
