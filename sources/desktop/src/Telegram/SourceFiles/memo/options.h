#pragma once

#include <QtCore/QJsonObject>

namespace Memo {

[[nodiscard]] QJsonValue Option(const char *name);
inline bool Enabled(const char *name) {
	return Option(name).toBool();
}
inline QString AppTitle() {
	return Enabled("original_look") ? u"Telegram"_q : u"Normagram"_q;
}
void RenameBundle();
void ApplyLook();
inline int RecentLimit() {
	return Option("recent_stickers_limit").toInt(200);
}

} // namespace Memo
