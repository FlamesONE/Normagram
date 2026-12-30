#pragma once

#include <sqlite3.h>
#include <array>
#include <filesystem>
#include <fstream>
#include <memory>
#include <set>
#include <string>
#include <system_error>
#include <vector>

namespace Memo::Backup {
namespace fs = std::filesystem;

struct Connection {
	sqlite3 *db = nullptr;
	Connection(const fs::path &path, int flags) {
		if (sqlite3_open_v2(path.c_str(), &db, flags, nullptr) == SQLITE_OK) {
			sqlite3_busy_timeout(db, 5000);
			sqlite3_exec(db, "PRAGMA trusted_schema=OFF", nullptr, nullptr, nullptr);
		} else {
			sqlite3_close(db);
			db = nullptr;
		}
	}
	Connection(const Connection &) = delete;
	~Connection() { sqlite3_close(db); }
	bool run(const std::string &sql) const {
		return db && sqlite3_exec(db, sql.c_str(), nullptr, nullptr, nullptr) == SQLITE_OK;
	}
	auto query(const std::string &sql) const {
		sqlite3_stmt *stmt = nullptr;
		if (db) sqlite3_prepare_v2(db, sql.c_str(), -1, &stmt, nullptr);
		return std::unique_ptr<sqlite3_stmt, decltype(&sqlite3_finalize)>(stmt, sqlite3_finalize);
	}
	int64_t number(const std::string &sql) const {
		const auto q = query(sql);
		return q && sqlite3_step(q.get()) == SQLITE_ROW ? sqlite3_column_int64(q.get(), 0) : -1;
	}
	bool valid() const {
		const auto q = query("PRAGMA integrity_check(1)");
		return q && sqlite3_step(q.get()) == SQLITE_ROW
			&& !sqlite3_stricmp(reinterpret_cast<const char*>(sqlite3_column_text(q.get(), 0)), "ok")
			&& number("PRAGMA user_version") == 1;
	}
};

inline bool Allowed(const fs::path &path) {
	const auto name = path.generic_string();
	if ((!name.starts_with("media/") && !name.starts_with("chat_copies/"))
		|| !name.ends_with(".bin") || name.size() > 240) return false;
	for (const auto &part : path) {
		if (part.empty() || part.string().starts_with('.') || part.string().find_first_not_of(
			"0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_.") != std::string::npos) return false;
	}
	return true;
}

inline std::string Owner(const std::string &name) {
	auto end = name.find('_');
	if (end != std::string::npos) end = name.find('_', end + 1);
	if (end != std::string::npos) end = name.find_first_of("_.", end + 1);
	return name.substr(0, end);
}

// Files of messages and chats that forbid copying are left out when "closed" chats are given.
inline bool Create(const fs::path &root, const fs::path &file, const std::set<std::string> *closed = nullptr) {
	auto ec = std::error_code();
	if (fs::exists(file, ec) || ec) return false;
	auto source = Connection(root / "memo.db", SQLITE_OPEN_READONLY);
	if (!source.valid()) return false;
	auto out = Connection(file, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE);
	if (!out.db) return false;
	const auto job = sqlite3_backup_init(out.db, "main", source.db, "main");
	if (!job) return false;
	const auto copied = sqlite3_backup_step(job, -1) == SQLITE_DONE;
	if (sqlite3_backup_finish(job) != SQLITE_OK || !copied || !out.valid()
		|| !out.run("PRAGMA journal_mode=DELETE; VACUUM; BEGIN; CREATE TABLE media_chunks("
			"path TEXT,part INTEGER,bytes BLOB,PRIMARY KEY(path,part)) WITHOUT ROWID")) return false;
	auto skipped = std::set<std::string>();
	if (closed) {
		const auto rows = out.query("SELECT account||'_'||peer||'_'||mid FROM (SELECT account,peer,mid,CAST(payload AS TEXT) AS body FROM messages"
			" UNION ALL SELECT account,peer,mid,CAST(payload AS TEXT) FROM edits) WHERE CASE WHEN json_valid(body) THEN json_extract(body,'$.protected') END");
		if (!rows) return false;
		auto rc = 0;
		while ((rc = sqlite3_step(rows.get())) == SQLITE_ROW) {
			skipped.emplace(reinterpret_cast<const char*>(sqlite3_column_text(rows.get(), 0)));
		}
		if (rc != SQLITE_DONE) return false;
	}
	const auto insert = out.query("INSERT INTO media_chunks VALUES(?,?,?)");
	if (!insert) return false;
	auto buffer = std::vector<char>(1024 * 1024);
	for (const auto folder : { "media", "chat_copies" }) {
		const auto base = root / folder;
		if (fs::is_symlink(base, ec)) return false;
		if (!fs::exists(base, ec)) {
			if (ec) return false;
			continue;
		}
		for (auto it = fs::recursive_directory_iterator(base, ec); !ec && it != fs::recursive_directory_iterator(); it.increment(ec)) {
			const auto path = it->path().lexically_relative(root);
			if (!Allowed(path) || it->is_symlink(ec) || !it->is_regular_file(ec)) continue;
			if (closed && folder == std::string("media")) {
				const auto owner = Owner(it->path().filename().string());
				if (skipped.contains(owner) || closed->contains(owner.substr(0, owner.rfind('_')))) continue;
			}
			auto input = std::ifstream(it->path(), std::ios::binary);
			auto part = 0;
			while (input.read(buffer.data(), buffer.size()) || input.gcount()) {
				auto q = insert.get();
				sqlite3_reset(q);
				if (sqlite3_bind_text(q, 1, path.c_str(), -1, SQLITE_TRANSIENT) != SQLITE_OK
					|| sqlite3_bind_int(q, 2, part++) != SQLITE_OK
					|| sqlite3_bind_blob(q, 3, buffer.data(), int(input.gcount()), SQLITE_TRANSIENT) != SQLITE_OK
					|| sqlite3_step(q) != SQLITE_DONE) return false;
			}
			if (!input.eof() || input.bad()) return false;
		}
		if (ec) return false;
	}
	return out.run("PRAGMA application_id=1313295665; COMMIT") && out.valid();
}

// Both devices can record the same edit with different local details.
inline std::string SameVersion(const std::string &mark) {
	const auto field = [](const std::string &source, const std::string &name) {
		const auto text = "CAST(" + source + " AS TEXT)";
		return "CASE WHEN json_valid(" + text + ") THEN coalesce(json_extract(" + text + ",'$." + name + "'),'') END";
	};
	return "(payload=" + mark + " OR (" + field("payload", "text") + "=" + field(mark, "text")
		+ " AND " + field("payload", "mediaId") + "=" + field(mark, "mediaId") + "))";
}

struct Summary {
	int64_t added = 0;
	int64_t existing = 0;
	int64_t files = 0;
	bool operator==(const Summary &) const = default;
};

inline bool Read(const fs::path &root, const fs::path &file, Summary &summary,
		const fs::path &stage = {}, void (*beforeCommit)() = nullptr) {
	const auto apply = !stage.empty();
	auto source = Connection(file, SQLITE_OPEN_READONLY);
	if (!source.run("BEGIN") || !source.valid() || source.number("PRAGMA application_id") != 1313295665
		|| source.number("SELECT count(*) FROM sqlite_master WHERE type IN ('trigger','view') OR sql LIKE 'CREATE VIRTUAL%'") != 0) return false;
	auto target = Connection(root / "memo.db", apply ? SQLITE_OPEN_READWRITE : SQLITE_OPEN_READONLY);
	if (!target.db || !target.run(apply ? "BEGIN IMMEDIATE" : "BEGIN")) return false;
	summary = {};
	for (const auto table : { "messages", "edits", "cache", "message_notes", "local_chats", "chat_copies", "chat_copy_items" }) {
		const auto name = std::string(table);
		const auto shape = target.query("SELECT * FROM " + name + " LIMIT 0");
		if (!shape) return false;
		auto columns = std::string();
		auto values = std::string();
		auto condition = std::string();
		for (auto i = 0; i < sqlite3_column_count(shape.get()); ++i) {
			const auto field = std::string(sqlite3_column_name(shape.get(), i));
			columns += (i ? "," : "") + field;
			const auto mark = "?" + std::to_string(i + 1);
			values += (i ? "," : "") + mark;
			const auto version = (name == "edits");
			if (field == "account" || field == "peer" || field == "mid" || (version && field == "stamp")) {
				if (!condition.empty()) condition += " AND ";
				condition += field + "=" + mark;
			} else if (version && field == "payload") {
				condition += " AND " + SameVersion(mark);
			}
		}
		const auto rows = source.query("SELECT " + columns + " FROM " + name);
		const auto find = target.query("SELECT 1 FROM " + name + " WHERE " + condition + " LIMIT 1");
		const auto local = (name == "local_chats");
		const auto insert = target.query("INSERT INTO " + name + "(" + columns + ") VALUES(" + values + ")"
			+ (local ? " ON CONFLICT(account,peer) DO UPDATE SET locked=max(locked,excluded.locked),"
				"note=CASE WHEN note='' THEN excluded.note ELSE note END" : ""));
		if (!rows || !find || !insert) return false;
		auto rc = 0;
		while ((rc = sqlite3_step(rows.get())) == SQLITE_ROW) {
			for (const auto q : { find.get(), insert.get() }) {
				sqlite3_reset(q);
				for (auto i = 0; i < sqlite3_bind_parameter_count(q); ++i) {
					if (sqlite3_column_type(rows.get(), i) == SQLITE_NULL
						|| sqlite3_bind_value(q, i + 1, sqlite3_column_value(rows.get(), i)) != SQLITE_OK) return false;
				}
			}
			const auto state = sqlite3_step(find.get());
			if (state == SQLITE_ROW) {
				if (apply && local && sqlite3_step(insert.get()) != SQLITE_DONE) return false;
				++summary.existing;
			} else if (state == SQLITE_DONE) {
				if (apply && sqlite3_step(insert.get()) != SQLITE_DONE) return false;
				++summary.added;
			} else return false;
		}
		if (rc != SQLITE_DONE) return false;
	}
	auto paths = std::vector<fs::path>();
	const auto chunks = source.query("SELECT path,part,bytes FROM media_chunks ORDER BY path,part");
	if (!chunks) return false;
	auto output = std::ofstream();
	auto ec = std::error_code();
	auto current = fs::path();
	auto part = 0;
	auto rc = 0;
	while ((rc = sqlite3_step(chunks.get())) == SQLITE_ROW) {
		const auto q = chunks.get();
		const auto text = reinterpret_cast<const char*>(sqlite3_column_text(q, 0));
		if (!text || sqlite3_column_bytes(q, 0) > 240) return false;
		const auto path = fs::path(std::string(text, sqlite3_column_bytes(q, 0)));
		if (path != current) {
			if (!Allowed(path)) return false;
			current = path;
			part = 0;
			for (auto p = path; !p.empty(); p = p.parent_path()) {
				if (fs::is_symlink(root / p, ec)) return false;
				if (ec && ec != std::errc::no_such_file_or_directory) return false;
			}
			if (!fs::exists(root / path, ec)) {
				if (ec) return false;
				paths.push_back(path);
				++summary.files;
			}
			if (output.is_open()) {
				output.close();
				if (!output) return false;
			}
			if (apply && !paths.empty() && paths.back() == path) {
				fs::create_directories((stage / path).parent_path(), ec);
				if (ec) return false;
				output.open(stage / path, std::ios::binary);
				if (!output) return false;
			}
		}
		const auto size = sqlite3_column_bytes(q, 2);
		if (sqlite3_column_int(q, 1) != part++ || size <= 0 || size > 1024 * 1024) return false;
		if (output.is_open() && !output.write(static_cast<const char*>(sqlite3_column_blob(q, 2)), size)) return false;
	}
	if (rc != SQLITE_DONE) return false;
	if (!apply) return true;
	if (output.is_open()) {
		output.close();
		if (!output) return false;
	}
	if (beforeCommit) beforeCommit();
	auto linked = std::vector<fs::path>();
	for (const auto &path : paths) {
		fs::create_directories((root / path).parent_path(), ec);
		if (!ec) fs::create_hard_link(stage / path, root / path, ec);
		if (ec) break;
		linked.push_back(root / path);
	}
	if (!ec && target.run("COMMIT")) return true;
	for (const auto &path : linked) fs::remove(path, ec);
	return false;
}

} // namespace Memo::Backup
