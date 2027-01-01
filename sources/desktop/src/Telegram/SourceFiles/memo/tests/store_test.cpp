#include "../recent.h"
#include "../store.h"
#include "../delivery_policy.h"
#include "../settings_values.h"
#include <unistd.h>
#include <sqlite3.h>
#include <cstdlib>

#include <cassert>
#include <filesystem>
#include <fstream>
#include <iostream>

namespace Memo {

struct SendDate {
	bool automatic;
};

} // namespace Memo

int main() {
	static_assert(Memo::Suppress(false, Memo::Receipt::Never));
	static_assert(!Memo::Suppress(true, Memo::Receipt::Always));
	static_assert(Memo::Suppress(true, Memo::Receipt::Default));
	static_assert(!Memo::Suppress(false, Memo::Receipt::Default));
	static_assert(Memo::ParseSilent("", true) == Memo::SilentMode::Ghost);
	static_assert(Memo::ParseSilent("never", true) == Memo::SilentMode::Never);
	using namespace Memo;
	namespace fs = std::filesystem;
	struct Flags { int v; };
	struct Request {
		enum Flag { f_schedule_date = 4 };
		Flags flags;
		SendDate date;
		int random;
	};
	const auto delayed = Prepare<Delivery<Request>, Request>(Flags{ 5 }, SendDate{ true }, 72);
	assert(delayed.request.flags.v == 5 && delayed.immediate->flags.v == 1);
	assert(delayed.request.random == delayed.immediate->random);
	const auto manual = Prepare<Delivery<Request>, Request>(Flags{ 5 }, SendDate{ false }, 72);
	assert(!manual.immediate && manual.request.flags.v == 5);
	assert(DeliveryTime(1000, 1010, true) == 1030 && DeliveryTime(1000, 1010, false) == 1010);
	auto pattern = std::string("memo-test-XXXXXX");
	const auto directory = mkdtemp(pattern.data());
	assert(directory);
	assert(AppliesToChat(true, 0, -32, false));
	assert(AppliesToChat(true, -32, -32, false));
	assert(!AppliesToChat(true, -32, -31, false));
	assert(!AppliesToChat(true, 0, 42, true));
	assert(!AppliesToChat(false, 0, 42, false));
	assert(HideMatch(true, false, true) && HideMatch(true, true, false));
	assert(!HideMatch(false, false, true) && !HideMatch(true, true, true));
	for (auto limit : { 0, 30, 100, 200 }) {
		auto pack = std::vector<int>{ 2, 2, 1 };
		auto times = std::vector<int>{ 101, 100, 70 };
		auto local = std::vector<int>{ 1, 3 };
		auto dates = std::vector<int>{ 102, 90 };
		for (auto i = 4; i <= 250; ++i) {
			local.push_back(i);
			dates.push_back(0);
		}
		MergeRecent(pack, times, local, dates, limit);
		assert(pack.size() == size_t(limit ? limit : 250) && times.size() == pack.size());
		assert(pack[0] == 1 && pack[1] == 2 && pack[2] == 3);
		auto empty = std::vector<int>();
		auto when = std::vector<int>();
		MergeRecent(empty, when, pack, times, limit);
		assert(empty == pack && when == times);
	}
	auto settings = HistorySettings();
	ReadFlags(settings, Fields, [](std::string_view key) -> std::optional<bool> {
		if (key == "save_edits") return false;
		if (key == "translucent") return true;
		return std::nullopt;
	});
	assert(settings.saveDeleted && !settings.saveEdits && settings.translucent);
	auto ghost = Ghost();
	assert(StoryDecision(ghost, false) == StoryMode::Ask);
	assert(ParseStoryMode("") == StoryMode::Ask);
	assert(ParseStoryMode("false") == StoryMode::Ask);
	for (const auto mode : { StoryMode::Ask, StoryMode::Incognito, StoryMode::Open }) {
		ghost.stories = ParseStoryMode(StoryKey(mode));
		assert(StoryDecision(ghost, false) == mode);
		assert(StoryDecision(ghost, true) == StoryMode::Open);
		ghost.enabled = true;
		assert(StoryDecision(ghost, false) == StoryMode::Incognito);
		ghost.enabled = false;
	}
	assert(!ghost.enabled && ghost.hide_read && ghost.hide_typing);
	ReadFlags(ghost, GhostFields, [](std::string_view key) -> std::optional<bool> {
		if (key == "enabled") return true;
		if (key == "hide_online") return false;
		return std::nullopt;
	});
	assert(ghost.enabled && !ghost.hide_online && ghost.hide_story_views);
	const auto config = fs::path(directory) / "settings.json";
	std::ofstream(config) << "{broken";
	assert(BackupDamaged(config));
	std::ofstream(config) << "{}";
	auto found = false;
	for (const auto &file : fs::directory_iterator(directory)) {
		if (file.path().string().starts_with(config.string() + ".broken-")) {
			auto content = std::string();
			std::getline(std::ifstream(file.path()), content);
			found = (content == "{broken");
		}
	}
	assert(found);
	const auto path = (fs::path(directory) / "memo.db").string();
	auto errors = std::vector<std::string>();
	const auto log = [&](std::string error) { errors.push_back(error); };
	const auto key = Key{ 1, 4, 12 };
	{
		auto db = Store(path, log);
		assert(db.ready());
		assert(!db.saveComments(key, { { {1, 77, 6}, 80, "rollback" }, { {2, 77, 7}, 82, "other account" } }));
		assert(db.comments(key, 0).empty());
		assert(db.saveComments(key, { { {1, 77, 5}, 84, "initial" }, { {1, 77, 4}, 81, "first" } }));
		assert(db.saveComment(key, { {1, 77, 5}, 84, "initial" }));
		assert(db.saveComment(key, { {1, 77, 5}, 84, "edited" }));
		assert(db.saveComment(key, { {1, 77, 4}, 81, "first" }));
		assert(!db.saveComment(key, { {2, 77, 4}, 81, "wrong account" }));
		assert(db.comments({2,4,12}).empty() && db.comments({1,5,12}).empty());
		assert(db.deleted({ key, 80, {} }));
		assert(sqlite3_exec(db.connection(),
			"INSERT INTO local_chats VALUES(1,4,'Robin',1),(2,4,'Other',0)",
			nullptr, nullptr, nullptr) == SQLITE_OK);
		assert(db.deleted({ key, 81, "duplicate" }));
		assert(db.deleted({ { 2, 4, 12 }, 80, "other" }));
		assert(db.deleted({ { 1, 4, 11 }, 70, "before" }));
		assert(db.deleted({ { 1, 4, 13 }, 90, "after" }));
		assert(db.edit({ key, 72, "first" }));
		assert(db.edit({ key, 73, "second" }));
		assert(!db.updatePayload({ key, 81, "wrong stamp" }));
		assert(db.updatePayload({ key, 80, "expired" }));
		assert(db.page(key, 12).front().payload == "expired");
		assert(db.restore(key));
		assert(!db.restore(key));
		assert(db.page(key, 12).empty() && db.versionCount(key) == 2);
		assert(db.deleted({ key, 80, {} }));
		assert(db.cache({ key, 80, "pending" }));
		assert(db.cached(key, 12).front().payload == "pending");
		assert(db.cache({ key, 80, "latest" }));
		assert(db.cached({ 1, 4, 10 }, 13).front().payload == "latest");
		assert(db.cache({ key, 80, "discard" }));
		assert(db.discard(key) && db.cached(key, 12).empty());
		assert(db.cache({ key, 80, "cached" }));
	}
	{
		auto db = Store(path, log);
		const auto comments = db.comments(key);
		assert(comments.size() == 2 && comments.front().payload == "first");
		assert(comments.back().payload == "edited" && comments.back().key.peer == 77);
		const auto rows = db.page(key, 12);
		assert(rows.size() == 1 && rows.front().payload.empty());
		assert(db.page({ 2, 4, 12 }, 12).front().payload == "other");
		assert(db.page({ 1, 4, 11 }, 12).size() == 2);
		assert(db.page(key, 13).size() == 2 && db.page(key, 11).empty());
		const auto edits = db.versions(key);
		assert(edits.size() == 2 && edits[0].payload == "first");
		assert(edits[1].date == 73 && edits[1].payload == "second");
		for (auto stmt = sqlite3_next_stmt(db.connection(), nullptr); stmt;
				stmt = sqlite3_next_stmt(db.connection(), stmt)) {
			sqlite3_stmt_status(stmt, SQLITE_STMTSTATUS_SORT, 1);
		}
		assert(db.page(key, key.message).size() == 1 && db.versions(key).size() == 2);
		for (auto stmt = sqlite3_next_stmt(db.connection(), nullptr); stmt;
				stmt = sqlite3_next_stmt(db.connection(), stmt)) {
			assert(sqlite3_stmt_status(stmt, SQLITE_STMTSTATUS_SORT, 0) == 0);
		}
		assert(db.cached(key, 12).size() == 1);
		assert(db.byMessage(1, 12).front().key.peer == 4);
		assert(db.discardDates(key, 80, 80) && db.cached(key, 12).empty());
		assert(db.remove(key) && db.page(key, 12).empty());
		assert(db.comments(key).empty());
		assert(db.versions(key).empty() && db.cached(key, 12).empty());
		assert(db.deleted({ { 1, 5, 13 }, 90, "tie" }));
		const auto first = db.browse(1, 0, {}, 1);
		assert(first.size() == 1 && first.front().key.peer == 5);
		const auto next = db.browse(1, 0, first.back(), 2);
		assert(next.size() == 2 && next.front().key.peer == 4);
		assert(db.browse(1, 4, next.front(), 10).size() == 1);
		assert(db.edit({ key, 93, "edit" }));
		assert(db.archiveBytes(1) == 18);
		assert(db.archiveBytes(2) == 5);
		assert(db.edit({ { 3, 4, 12 }, 94, "alone" }));
		assert(db.archiveBytes(3) == 5);
		for (int i = 1; i <= 55; ++i) assert(db.saveComment(key, { {1,77,i}, 80, "x" }));
		assert(db.comments(key).size() == 41 && db.comments(key,40).size() == 15);
		assert(db.archiveBytes(1) == 73);
		assert(db.clearArchive(1));
		assert(db.comments(key).empty());
		assert(db.archiveBytes(1) == 0 && db.versions(key).empty());
		assert(db.browse(2, 0, {}, 1).front().payload == "other");
		assert(errors.empty());
	}
	{
		const auto large = (fs::path(directory) / "large.db").string();
		auto db = Store(large, log);
		assert(db.deleted({ key, 80, std::string(8 * 1024 * 1024, 'a') }));
		assert(sqlite3_wal_checkpoint(db.connection(), nullptr) == SQLITE_OK);
		assert(db.edit({ key, 81, "edit" }));
		assert(fs::file_size(large + "-wal") <= 4 * 1024 * 1024);
		assert(db.archiveBytes(1) == 8 * 1024 * 1024 + 4);
	}
	auto raw = static_cast<sqlite3*>(nullptr);
	assert(sqlite3_open(path.c_str(), &raw) == SQLITE_OK);
	const auto pragma = [&](const char *sql) {
		auto stmt = static_cast<sqlite3_stmt*>(nullptr);
		assert(sqlite3_prepare_v2(raw, sql, -1, &stmt, nullptr) == SQLITE_OK);
		assert(sqlite3_step(stmt) == SQLITE_ROW);
		const auto value = std::string(
			reinterpret_cast<const char*>(sqlite3_column_text(stmt, 0)));
		assert(sqlite3_finalize(stmt) == SQLITE_OK);
		return value;
	};
	assert(pragma("PRAGMA journal_mode") == "wal");
	assert(pragma("PRAGMA user_version") == "1");
	auto local = static_cast<sqlite3_stmt*>(nullptr);
	assert(sqlite3_prepare_v2(raw, "SELECT count(*) FROM local_chats WHERE "
		"(account=1 AND note='Robin' AND locked=1) OR (account=2 AND note='Other' AND locked=0)",
		-1, &local, nullptr) == SQLITE_OK);
	assert(sqlite3_step(local) == SQLITE_ROW && sqlite3_column_int(local, 0) == 2);
	sqlite3_finalize(local);
	assert(sqlite3_exec(raw, "PRAGMA user_version=99", nullptr, nullptr, nullptr) == SQLITE_OK);
	assert(sqlite3_close(raw) == SQLITE_OK);
	auto future = Store(path, log);
	assert(!future.ready() && !errors.empty());
	assert(sqlite3_open(path.c_str(), &raw) == SQLITE_OK);
	assert(pragma("PRAGMA user_version") == "99");
	assert(sqlite3_close(raw) == SQLITE_OK);
	errors.clear();
	const auto damaged = (fs::path(directory) / "broken.db").string();
	std::ofstream(damaged) << "damaged database";
	auto broken = Store(damaged, log);
	assert(!broken.ready() && !errors.empty());
	auto copies = 0;
	for (const auto &file : fs::directory_iterator(directory)) {
		if (file.path().string().ends_with("-shm") || file.path().string().ends_with("-wal")) {
			continue;
		}
		if (file.path() == damaged
			|| file.path().string().starts_with(damaged + ".backup-")) {
			auto bytes = std::string();
			std::getline(std::ifstream(file.path()), bytes);
			assert(bytes == "damaged database");
			++copies;
		}
	}
	assert(copies == 2);
	fs::remove_all(directory);
	std::cout << "PASS local notes and locks, filter scope, exclusions, inversion, delivery fallback, manual schedule, pagination, account cleanup, byte totals, settings defaults, settings backup, restore, batching, exit flush, empty, duplicate, accounts, edits, reopen, bounds, cache, erase, WAL, schema, future version, corruption backup\n";
}
