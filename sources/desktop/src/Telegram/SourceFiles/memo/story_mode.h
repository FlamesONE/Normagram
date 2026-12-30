#pragma once

#include "main/main_session.h"

namespace Memo {

inline std::map<Main::Session*, bool> Viewing;

inline void ViewingStory(Main::Session *session, std::optional<bool> hidden) {
	if (!hidden) {
		Viewing.erase(session);
		return;
	}
	if (!Viewing.contains(session)) {
		session->lifetime().add([=] { Viewing.erase(session); });
	}
	Viewing[session] = *hidden;
}

} // namespace Memo
