#pragma once

#include <array>
#include <chrono>
#include <cstdint>
#include <filesystem>
#include <optional>
#include <string_view>
#include <utility>

namespace Memo {

enum class StoryMode { Ask, Incognito, Open };

constexpr StoryMode ParseStoryMode(std::string_view value) {
	return value == "incognito" ? StoryMode::Incognito
		: value == "open" ? StoryMode::Open : StoryMode::Ask;
}

constexpr const char *StoryKey(StoryMode mode) {
	return mode == StoryMode::Incognito ? "incognito"
		: mode == StoryMode::Open ? "open" : "ask";
}

enum class Receipt { Default, Never, Always };
enum class SilentMode { Never, Ghost, Always };

constexpr bool Suppress(bool hidden, Receipt rule) {
	return rule == Receipt::Default ? hidden : rule == Receipt::Never;
}

constexpr SilentMode ParseSilent(std::string_view value, bool legacy) {
	return value == "always" ? SilentMode::Always
		: value == "ghost" || (value.empty() && legacy) ? SilentMode::Ghost
		: SilentMode::Never;
}

constexpr const char *SilentKey(SilentMode mode) {
	return mode == SilentMode::Always ? "always"
		: mode == SilentMode::Ghost ? "ghost" : "never";
}

struct Ghost {
	bool enabled = false;
	bool hide_read = true;
	bool hide_story_views = true;
	bool hide_online = true;
	bool hide_typing = true;
	bool offline_after_online = false;
	bool read_after_reply = true;
	bool schedule_messages = false;
	bool read_after_reaction = false;
	bool read_after_poll = false;
	SilentMode silent = SilentMode::Never;
	StoryMode stories = StoryMode::Ask;
};

constexpr StoryMode StoryDecision(const Ghost &ghost, bool self) {
	return self ? StoryMode::Open
		: ghost.enabled && ghost.hide_story_views ? StoryMode::Incognito
		: ghost.stories;
}

constexpr bool AppliesToChat(
		bool enabled,
		std::int64_t scope,
		std::int64_t chat,
		bool excluded) {
	return enabled && !excluded && (!scope || scope == chat);
}

constexpr bool HideMatch(bool valid, bool matched, bool reversed) {
	return valid && matched != reversed;
}

struct HistorySettings {
	bool saveDeleted = true;
	bool saveEdits = true;
	bool saveBots = true;
	bool saveMedia = true;
	int mediaLimitMB = 2048;
	bool saveExpired = false;
	bool showDeletedLabel = true;
	bool translucent = true;
};

constexpr auto GhostFields = std::array{
	std::pair{ "enabled", &Ghost::enabled },
	std::pair{ "hide_read", &Ghost::hide_read },
	std::pair{ "hide_story_views", &Ghost::hide_story_views },
	std::pair{ "hide_online", &Ghost::hide_online },
	std::pair{ "hide_typing", &Ghost::hide_typing },
	std::pair{ "offline_after_online", &Ghost::offline_after_online },
	std::pair{ "read_after_reply", &Ghost::read_after_reply },
	std::pair{ "schedule_messages", &Ghost::schedule_messages },
	std::pair{ "read_after_reaction", &Ghost::read_after_reaction },
	std::pair{ "read_after_poll", &Ghost::read_after_poll },
};

constexpr auto Fields = std::array{
	std::pair{ "save_deleted", &HistorySettings::saveDeleted },
	std::pair{ "save_edits", &HistorySettings::saveEdits },
	std::pair{ "save_bots", &HistorySettings::saveBots },
	std::pair{ "save_media", &HistorySettings::saveMedia },
	std::pair{ "save_expired", &HistorySettings::saveExpired },
	std::pair{ "show_label", &HistorySettings::showDeletedLabel },
	std::pair{ "translucent", &HistorySettings::translucent },
};

template <typename Values, typename FieldsList, typename Lookup>
void ReadFlags(Values &values, const FieldsList &fields, Lookup lookup) {
	for (const auto &[key, member] : fields) {
		if (const auto value = lookup(key)) {
			values.*member = *value;
		}
	}
}

inline bool BackupDamaged(const std::filesystem::path &path) {
	auto error = std::error_code();
	const auto timestamp = std::chrono::system_clock::now().time_since_epoch();
	return std::filesystem::copy_file(
		path,
		path.string() + ".broken-" + std::to_string(timestamp.count()),
		error);
}

} // namespace Memo
