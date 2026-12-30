#include "memo/rules.h"
#include "memo/preferences.h"

#include "settings.h"

#include <QtCore/QDir>
#include <QtCore/QJsonArray>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonObject>
#include <QtCore/QSaveFile>

namespace Memo {
namespace {

rpl::event_stream<> Changed;

auto Lookup(const QJsonObject &object) {
	return [&](const char *key) -> std::optional<bool> {
		const auto value = object.value(QLatin1String(key));
		if (!value.isBool()) {
			return std::nullopt;
		}
		return value.toBool();
	};
}

Ghost ReadGhost(QJsonObject object) {
	auto result = Ghost();
	ReadFlags(result, GhostFields, Lookup(object));
	result.silent = ParseSilent(object.value(u"silent_mode"_q).toString().toStdString(),
		object.value(u"send_silently"_q).toBool());
	result.stories = ParseStoryMode(object.value(u"story_view_mode"_q).toString().toStdString());
	return result;
}

QJsonObject WriteGhost(const Ghost &ghost) {
	auto result = QJsonObject();
	result.insert(u"silent_mode"_q, QString::fromLatin1(SilentKey(ghost.silent)));
	result.insert(u"story_view_mode"_q, QString::fromLatin1(StoryKey(ghost.stories)));
	for (const auto &[key, member] : GhostFields) {
		result.insert(QLatin1String(key), ghost.*member);
	}
	return result;
}

QJsonObject Defaults() {
	return {
		{ u"bubble_width"_q, 430 }, { u"bubble_radius"_q, 16 }, { u"avatar_radius"_q, 50 },
		{ u"deleted_opacity"_q, 62 }, { u"deleted_mark"_q, QString() },
		{ u"compact_chats"_q, false }, { u"original_look"_q, false }, { u"night_schedule"_q, false },
		{ u"night_start"_q, 22 }, { u"night_end"_q, 7 }, { u"account_accents"_q, QJsonObject() },
		{ u"tray_ghost"_q, true }, { u"tray_stream"_q, false }, { u"tray_recent"_q, false },
		{ u"beacon_words"_q, QString() },
		{ u"beacon_muted"_q, false },
		{ u"keep_deleted_notification"_q, false },
		{ u"filter_show"_q, false },
		{ u"unanswered_hours"_q, 0 },
		{ u"voice_autoplay"_q, true },
		{ u"voice_resume"_q, true },
		{ u"round_light"_q, false },
		{ u"message_menu"_q, QJsonArray{ u"msg_repeat"_q, u"msg_more"_q, u"details"_q, u"msg_note"_q,
			u"msg_remind"_q, u"msg_author"_q, u"create"_q, u"ban"_q, u"msg_mine"_q } },
		{ u"show_ghost_status"_q, false },
		{ u"exclusions"_q, QJsonObject() },
		{ u"history_chats"_q, QJsonObject() },
		{ u"show_deleted_time"_q, false },
		{ u"save_chat_on_delete"_q, u"ask"_q },
		{ u"save_view_once"_q, false },
		{ u"collapse_deleted"_q, false },
		{ u"deleted_in_preview"_q, false },
		{ u"recent_stickers_limit"_q, 200 },
		{ u"frequent_stickers"_q, false },
		{ u"ghost_until"_q, QJsonObject() },
		{ u"ghost_shortcut"_q, QString() },
		{ u"only_added_stickers"_q, false },
		{ u"hide_greeting_sticker"_q, false },
	};
}

QString Path() {
	return Directory() + u"settings.json"_q;
}

std::optional<Settings> Parse(const QByteArray &bytes, bool strict = false) {
	const auto document = QJsonDocument::fromJson(bytes);
	if (!document.isObject()) {
		return std::nullopt;
	}
	const auto object = document.object();
	auto result = Settings();
	const auto defaults = Defaults();
	for (auto i = defaults.begin(); i != defaults.end(); ++i) {
		const auto value = object.value(i.key());
		if (value.isUndefined()) {
			continue;
		}
		const auto outside = [&](int low, int high) { const auto n = value.toInt(-1); return n < low || n > high; };
		if (value.type() != i.value().type()
			|| (i.key() == u"bubble_radius" && outside(1, 18))
			|| (i.key() == u"avatar_radius" && outside(1, 50))
			|| (i.key() == u"bubble_width" && outside(320, 720))
			|| (i.key() == u"deleted_opacity" && outside(30, 100))
			|| (i.key() == u"deleted_mark" && value.toString().size() > 16)
			|| ((i.key() == u"night_start" || i.key() == u"night_end") && outside(0, 23))
			|| (i.key() == u"beacon_words" && value.toString().size() > 1024)
			|| (i.key() == u"unanswered_hours" && !QList<int>{ 0, 1, 6, 12, 24, 48, 72, 168 }.contains(value.toInt(-1)))
			|| (i.key() == u"save_chat_on_delete" && value != u"ask"_q && value != u"always"_q)
			|| (i.key() == u"recent_stickers_limit"
				&& !QList<int>{ 0, 30, 100, 200 }.contains(value.toInt(-1)))) {
			if (strict) {
				return std::nullopt;
			}
			continue;
		}
		if (i.key() == u"message_menu") {
			if (value.toArray() == QJsonArray{ u"details"_q, u"msg_repeat"_q, u"msg_note"_q,
			u"msg_remind"_q, u"msg_more"_q, u"msg_author"_q, u"create"_q, u"ban"_q, u"msg_mine"_q }) continue;
			auto remaining = i.value().toArray();
			auto valid = true;
			for (const auto entry : value.toArray()) {
				auto name = entry.toString();
				if (name.startsWith('-') && name != u"-msg_more") name.remove(0, 1);
				auto index = 0;
				while (index < remaining.size() && remaining.at(index) != name) ++index;
				if (index == remaining.size()) { valid = false; break; }
				remaining.removeAt(index);
			}
			if (!valid || !remaining.isEmpty()) {
				if (strict) return std::nullopt;
				continue;
			}
		}
		if (i.key() == u"ghost_until") {
			const auto dates = value.toObject();
			for (auto d = dates.begin(); d != dates.end(); ++d) {
				if ((d.key() != u"global" && !d.key().toULongLong()) || d.value().toInteger() <= 0) {
					return std::nullopt;
				}
			}
		}
		if (i.key() == u"exclusions") {
			const auto chats = value.toObject();
			for (auto chat = chats.begin(); chat != chats.end(); ++chat) {
				if (!chat.value().isObject()) {
					return std::nullopt;
				}
				for (const auto rule : chat.value().toObject()) {
					if (rule != u"always"_q && rule != u"never"_q && rule != u"default"_q) {
						return std::nullopt;
					}
				}
			}
		}
		result.options.insert(i.key(), value);
	}
	const auto valid = [](const QJsonObject &data, const auto &fields) {
		for (const auto &[name, field] : fields) {
			const auto value = data.value(QLatin1String(name));
			if (!value.isUndefined() && !value.isBool()) {
				return false;
			}
		}
		return true;
	};
	const auto validGhost = [&](const QJsonObject &data) {
		const auto mode = data.value(u"story_view_mode"_q);
		const auto silent = data.value(u"silent_mode"_q);
		const auto legacy = data.value(u"send_silently"_q);
		return (silent.isUndefined() || silent == u"never"_q || silent == u"ghost"_q || silent == u"always"_q)
			&& (legacy.isUndefined() || legacy.isBool())
			&& valid(data, GhostFields) && (mode.isUndefined()
			|| mode.toString() == u"ask" || mode.toString() == u"open"
			|| mode.toString() == u"incognito");
	};
	const auto ghost = object.value(u"ghost"_q);
	const auto profiles = object.value(u"ghost_accounts"_q);
	const auto separate = object.value(u"ghost_per_account"_q);
	if (strict && (!valid(object, Fields) || !valid(object, FilterFields)
		|| !valid(object, ChatFields) || !validGhost(ghost.toObject())
		|| (!ghost.isUndefined() && !ghost.isObject())
		|| (!profiles.isUndefined() && !profiles.isObject())
		|| (!separate.isUndefined() && !separate.isBool()))) {
		return std::nullopt;
	}
	ReadFlags(result, Fields, Lookup(object));
	if (!strict && !object.value(u"translucent_explicit"_q).toBool()) {
		result.translucent = true;
	}
	ReadFlags(result, FilterFields, Lookup(object));
	ReadFlags(result, ChatFields, Lookup(object));
	const auto format = object.value(u"show_peer_id"_q).toString();
	if (format == u"telegram"_q || format == u"bot_api"_q || format == u"off"_q) {
		result.showPeerId = format;
	} else if (strict && object.contains(u"show_peer_id"_q)) {
		return std::nullopt;
	}
	for (const auto key : { u"filters"_q, u"filter_exclusions"_q, u"shadow_ban"_q }) {
		if (strict && object.contains(key) && !object.value(key).isArray()) {
			return std::nullopt;
		}
	}
	for (const auto &entry : object.value(u"filters"_q).toArray()) {
		const auto data = entry.toObject();
		auto filter = Filter();
		filter.id = data.value(u"id"_q).toInteger();
		filter.peer = data.value(u"peer"_q).toInteger();
		filter.enabled = data.value(u"enabled"_q).toBool(true);
		filter.reversed = data.value(u"reversed"_q).toBool();
		filter.expression = QRegularExpression(data.value(u"pattern"_q).toString());
		if (data.value(u"ignore_case"_q).toBool()) {
			filter.expression.setPatternOptions(QRegularExpression::CaseInsensitiveOption);
		}
		if (!filter.id || result.filters.contains(filter.id)
			|| !PrepareRule(filter)
			|| !data.value(u"enabled"_q).isBool() || !data.value(u"reversed"_q).isBool()
			|| !data.value(u"ignore_case"_q).isBool()
			|| data.value(u"peer"_q).toInteger(INT64_MIN) == INT64_MIN) {
			if (strict) return std::nullopt;
			continue;
		}
		result.filters.emplace(filter.id, std::move(filter));
	}
	for (const auto &entry : object.value(u"filter_exclusions"_q).toArray()) {
		const auto data = entry.toObject();
		const auto i = result.filters.find(data.value(u"filter_id"_q).toInteger());
		const auto peer = data.value(u"peer"_q).toInteger();
		if (i != result.filters.end() && peer) {
			i->second.exclusions.emplace(peer);
		} else if (strict) {
			return std::nullopt;
		}
	}
	for (const auto &entry : object.value(u"shadow_ban"_q).toArray()) {
		if (entry.toInteger()) {
			result.shadowBan.emplace(entry.toInteger());
		} else if (strict) {
			return std::nullopt;
		}
	}
	const auto limit = object.value(u"media_limit_mb"_q).toInt(-1);
	if (limit >= 0) {
		result.mediaLimitMB = limit;
	} else if (strict && object.contains(u"media_limit_mb"_q)) {
		return std::nullopt;
	}
	result.ghost = ReadGhost(object.value(u"ghost"_q).toObject());
	result.perAccount = object.value(u"ghost_per_account"_q).toBool();
	const auto accounts = object.value(u"ghost_accounts"_q).toObject();
	for (auto i = accounts.begin(); i != accounts.end(); ++i) {
		if (strict && (!i.key().toULongLong() || !i.value().isObject()
			|| !validGhost(i.value().toObject()))) {
			return std::nullopt;
		}
		if (i.key().toULongLong() && i.value().isObject()) {
			result.accounts.emplace(i.key(), ReadGhost(i.value().toObject()));
		}
	}
	return result;
}

Settings Load() {
	auto file = QFile(Path());
	if (file.exists()) {
		if (file.open(QIODevice::ReadOnly)) {
			if (const auto parsed = Parse(file.readAll())) {
				return *parsed;
			}
		}
		LOG(("Memo: cannot read settings, using defaults."));
	}
	return {};
}

Settings &Current() {
	static auto result = Load();
	return result;
}

} // namespace

bool PrepareRule(Filter &rule) {
	const auto pattern = rule.expression.pattern();
	if (pattern.isEmpty() || pattern.size() > 2048 || !rule.expression.isValid()) {
		return false;
	}
	rule.bounded = QRegularExpression(
		u"(*LIMIT_MATCH=20000)(*LIMIT_DEPTH=128)"_q + pattern,
		rule.expression.patternOptions());
	return rule.bounded.isValid();
}

QString Directory() {
	const auto path = cWorkingDir() + u"memo/"_q;
	QDir().mkpath(path);
	return path;
}

const Settings &Preferences() {
	return Current();
}

QJsonValue Option(const char *name) {
	static const auto defaults = Defaults();
	const auto key = QLatin1String(name);
	const auto value = Preferences().options.value(key);
	return value.isUndefined() ? defaults.value(key) : value;
}

QByteArray Encode(const Settings &settings) {
	auto object = Defaults();
	for (auto i = settings.options.begin(); i != settings.options.end(); ++i) {
		object.insert(i.key(), i.value());
	}
	object.insert(u"translucent_explicit"_q, true);
	for (const auto &[key, member] : Fields) {
		object.insert(QLatin1String(key), settings.*member);
	}
	for (const auto &[key, member] : FilterFields) {
		object.insert(QLatin1String(key), settings.*member);
	}
	for (const auto &[key, member] : ChatFields) {
		object.insert(QLatin1String(key), settings.*member);
	}
	auto rules = QJsonArray();
	auto exclusions = QJsonArray();
	auto banned = QJsonArray();
	for (const auto &[id, filter] : settings.filters) {
		rules.append(QJsonObject{
			{ u"id"_q, id },
			{ u"pattern"_q, filter.expression.pattern() },
			{ u"enabled"_q, filter.enabled },
			{ u"reversed"_q, filter.reversed },
			{ u"ignore_case"_q, filter.expression.patternOptions().testFlag(
				QRegularExpression::CaseInsensitiveOption) },
			{ u"peer"_q, filter.peer },
		});
		for (const auto peer : filter.exclusions) {
			exclusions.append(QJsonObject{ { u"filter_id"_q, id }, { u"peer"_q, peer } });
		}
	}
	for (const auto peer : settings.shadowBan) {
		banned.append(peer);
	}
	object.insert(u"filters"_q, rules);
	object.insert(u"filter_exclusions"_q, exclusions);
	object.insert(u"shadow_ban"_q, banned);
	object.insert(u"show_peer_id"_q, settings.showPeerId);
	object.insert(u"media_limit_mb"_q, settings.mediaLimitMB);
	object.insert(u"ghost"_q, WriteGhost(settings.ghost));
	object.insert(u"ghost_per_account"_q, settings.perAccount);
	auto accounts = QJsonObject();
	for (const auto &[key, ghost] : settings.accounts) {
		accounts.insert(key, WriteGhost(ghost));
	}
	object.insert(u"ghost_accounts"_q, accounts);
	return QJsonDocument(object).toJson();
}

bool ImportSettings(const QByteArray &json) {
	const auto parsed = Parse(json, true);
	if (!parsed) {
		return false;
	}
	return SaveSettings(*parsed);
}

QByteArray ExportSettings() {
	return Encode(Preferences());
}

rpl::producer<> Changes() {
	return Changed.events();
}

bool SaveSettings(const Settings &settings) {
	auto old = QFile(Path());
	if (old.exists()) {
		if (!old.open(QIODevice::ReadOnly)) {
			return false;
		}
		const auto bad = !Parse(old.readAll());
		old.close();
		if (bad && !BackupDamaged(Path().toStdString())) {
			return false;
		}
	}
	const auto json = Encode(settings);
	auto file = QSaveFile(Path());
	if (!file.open(QIODevice::WriteOnly)
		|| file.write(json) != json.size()
		|| !file.commit()) {
		return false;
	}
	Current() = settings;
	RefreshFilters();
	Changed.fire({});
	return true;
}

} // namespace Memo
