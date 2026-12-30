#pragma once

#include "memo/options.h"
#include "memo/settings_values.h"

#include <map>
#include <set>
#include <QtCore/QRegularExpression>
#include <QtCore/QByteArray>
#include <QtCore/QString>

namespace Memo {

struct Filter {
	qint64 id = 0;
	QRegularExpression expression;
	QRegularExpression bounded;
	bool enabled = true;
	bool reversed = false;
	qint64 peer = 0;
	std::set<qint64> exclusions;
};

struct Settings : HistorySettings {
	QJsonObject options;
	bool filtersEnabled = true;
	bool filtersInChats = true;
	bool hideBlocked = false;
	std::map<qint64, Filter> filters;
	std::set<qint64> shadowBan;
	QString showPeerId = QStringLiteral("off");
	bool seconds = false;
	bool sticker = false;
	bool gif = false;
	bool voice = false;
	bool round = false;
	bool ads = false;
	bool stories = false;
	bool similar = false;
	bool premium = false;
	bool allChats = false;
	Ghost ghost;
	std::map<QString, Ghost> accounts;
	bool perAccount = false;
};

constexpr auto FilterFields = std::array{
	std::pair{ "filters_enabled", &Settings::filtersEnabled },
	std::pair{ "filters_in_chats", &Settings::filtersInChats },
	std::pair{ "hide_blocked", &Settings::hideBlocked },
};
constexpr auto ChatFields = std::array{
	std::pair{ "show_seconds", &Settings::seconds },
	std::pair{ "confirm_sticker", &Settings::sticker },
	std::pair{ "confirm_gif", &Settings::gif },
	std::pair{ "confirm_voice", &Settings::voice },
	std::pair{ "confirm_round", &Settings::round },
	std::pair{ "hide_ads", &Settings::ads },
	std::pair{ "hide_stories", &Settings::stories },
	std::pair{ "hide_similar_channels", &Settings::similar },
	std::pair{ "hide_premium_status", &Settings::premium },
	std::pair{ "hide_all_chats_folder", &Settings::allChats },
};

[[nodiscard]] bool PrepareRule(Filter &rule);
[[nodiscard]] QString Directory();
[[nodiscard]] const Settings &Preferences();
[[nodiscard]] QByteArray ExportSettings();
[[nodiscard]] bool SaveSettings(const Settings &settings);
[[nodiscard]] rpl::producer<> Changes();
[[nodiscard]] bool ImportSettings(const QByteArray &json);

} // namespace Memo
