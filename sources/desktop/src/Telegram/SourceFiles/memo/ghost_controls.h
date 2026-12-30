#pragma once

#include "memo/ghost.h"
#include "memo/strings.h"
#include "main/main_session.h"
#include <QtCore/QDateTime>

namespace Window { class SessionController; }
namespace Ui { class RpWidget; }

namespace Memo {

inline QString DeadlineKey(Main::Session *session) {
	return Preferences().perAccount ? QString::number(session->userId().bare) : u"global"_q;
}

inline qint64 Deadline(Main::Session *session) {
	return Option("ghost_until").toObject().value(DeadlineKey(session)).toInteger();
}

inline bool SetGhost(Main::Session *session, bool enabled, qint64 until = 0) {
	auto settings = Preferences();
	auto mode = Mode(session);
	mode.enabled = enabled;
	const auto key = DeadlineKey(session);
	auto dates = settings.options.value(u"ghost_until"_q).toObject();
	if (enabled && until) dates.insert(key, until);
	else dates.remove(key);
	settings.options.insert(u"ghost_until"_q, dates);
	if (settings.perAccount) settings.accounts[key] = mode;
	else settings.ghost = mode;
	return SaveSettings(settings);
}

inline QString Summary(Ghost mode) {
	if (!mode.enabled) return Text("ghost_on");
	auto list = QStringList();
	if (mode.hide_read) list.push_back(Text("g_read"));
	if (mode.hide_online) list.push_back(Text("g_online"));
	if (mode.hide_typing) list.push_back(Text("g_typing"));
	if (mode.hide_story_views) list.push_back(Text("g_stories"));
	return Text("g_active") + (list.empty() ? QString() : u". "_q + Text("g_hidden").arg(list.join(u", "_q)));
}

struct Activity {
	QStringList entries;
	bool warned = false;
	rpl::event_stream<> warnings;
};

inline Activity &Trail(Main::Session *session) {
	static auto logs = std::map<Main::Session*, Activity>();
	const auto [i, added] = logs.try_emplace(session);
	if (added) session->lifetime().add([=] { logs.erase(session); });
	return i->second;
}

inline void RecordActivity(Main::Session *session, QString label) {
	auto &list = Trail(session).entries;
	list.push_front(QTime::currentTime().toString(u"HH:mm:ss"_q) + u"  "_q + label);
	if (list.size() > 200) list.removeLast();
}

inline void WarnRead(Main::Session *session) {
	auto &trail = Trail(session);
	if (!std::exchange(trail.warned, true)) trail.warnings.fire({});
}

void GhostPanel(Window::SessionController *controller);
void BindGhost(Ui::RpWidget *parent, Window::SessionController *controller);

} // namespace Memo
