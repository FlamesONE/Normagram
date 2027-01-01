#include "store.h"

#include <sqlite3.h>
#include <chrono>
#include <filesystem>
#include <memory>

namespace Memo {
namespace {

constexpr auto Schema = R"(
BEGIN IMMEDIATE;
CREATE TABLE IF NOT EXISTS messages(
 account INTEGER, peer INTEGER, mid INTEGER, stamp INTEGER, payload BLOB,
 PRIMARY KEY(account,peer,mid)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS cache(
 account INTEGER, peer INTEGER, mid INTEGER, stamp INTEGER, payload BLOB,
 PRIMARY KEY(account,peer,mid)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS cache_mid ON cache(account,mid);
CREATE TABLE IF NOT EXISTS edits(
 account INTEGER, peer INTEGER, mid INTEGER, stamp INTEGER, payload BLOB);
CREATE INDEX IF NOT EXISTS edits_key ON edits(account,peer,mid);
PRAGMA user_version=1;
COMMIT;
)";

using Statement = std::unique_ptr<sqlite3_stmt, decltype(&sqlite3_finalize)>;

Statement Prepare(sqlite3 *db, const char *sql) {
	auto raw = static_cast<sqlite3_stmt*>(nullptr);
	sqlite3_prepare_v2(db, sql, -1, &raw, nullptr);
	return Statement(raw, sqlite3_finalize);
}

bool EnableWal(sqlite3 *db) {
	const auto stmt = Prepare(db, "PRAGMA journal_mode=WAL");
	if (!stmt || sqlite3_step(stmt.get()) != SQLITE_ROW) {
		return false;
	}
	const auto mode = sqlite3_column_text(stmt.get(), 0);
	return mode && !sqlite3_stricmp(reinterpret_cast<const char*>(mode), "wal");
}

bool Bind(sqlite3_stmt *stmt, Key key) {
	return stmt
		&& sqlite3_bind_int64(stmt, 1, key.account) == SQLITE_OK
		&& sqlite3_bind_int64(stmt, 2, key.peer) == SQLITE_OK
		&& sqlite3_bind_int64(stmt, 3, key.message) == SQLITE_OK;
}

} // namespace

Store::Store(const std::string &path, std::function<void(std::string)> log)
: _log(std::move(log)) {
	if (sqlite3_open(path.c_str(), &_db) == SQLITE_OK) {
		sqlite3_busy_timeout(_db, 250);
		const auto version = [&] {
			const auto stmt = Prepare(_db, "PRAGMA user_version");
			return (stmt && sqlite3_step(stmt.get()) == SQLITE_ROW)
				? sqlite3_column_int(stmt.get(), 0)
				: -1;
		}();
		if (version < 0 || version > 1) {
			_log("Memo database schema unavailable or unsupported: "
				+ std::to_string(version));
		}
		if ((version == 0 || version == 1)
			&& EnableWal(_db)
			&& execute("PRAGMA synchronous=NORMAL")
			&& (version == 1 || execute(Schema))
			&& execute("SELECT account,peer,mid,stamp,payload FROM messages"
				" UNION ALL SELECT * FROM edits UNION ALL SELECT * FROM cache LIMIT 0")
			&& execute(R"(
CREATE TABLE IF NOT EXISTS post_comments(account INTEGER,peer INTEGER,mid INTEGER,discussion INTEGER,cid INTEGER,stamp INTEGER,payload BLOB,PRIMARY KEY(account,peer,mid,discussion,cid)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS post_comments_order ON post_comments(account,peer,mid,stamp,cid);
CREATE TABLE IF NOT EXISTS local_chats(account INTEGER NOT NULL,peer INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',locked INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,peer));
CREATE TABLE IF NOT EXISTS message_notes(account INTEGER NOT NULL,peer INTEGER NOT NULL,mid INTEGER NOT NULL,note TEXT NOT NULL DEFAULT '',due INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account,peer,mid));
CREATE INDEX IF NOT EXISTS notes_due ON message_notes(account,due);
CREATE TABLE IF NOT EXISTS chat_copies(account INTEGER NOT NULL, peer INTEGER NOT NULL, title TEXT NOT NULL, stamp INTEGER NOT NULL, state TEXT NOT NULL, mode TEXT NOT NULL, protected INTEGER NOT NULL, expected INTEGER NOT NULL, cursor INTEGER NOT NULL, PRIMARY KEY(account,peer));
CREATE TABLE IF NOT EXISTS chat_copy_items(account INTEGER NOT NULL, peer INTEGER NOT NULL, mid INTEGER NOT NULL, stamp INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(account,peer,mid));
)")
			&& execute("CREATE INDEX IF NOT EXISTS archive_date ON messages(account,stamp,peer,mid)")
			&& execute("CREATE INDEX IF NOT EXISTS archive_peer ON messages(account,peer,stamp,mid)")) {
			execute("PRAGMA journal_size_limit=4194304");
			return;
		}
	}
	_log(std::string("Cannot open Memo database: ") + sqlite3_errmsg(_db));
	const auto suffix = ".backup-" + std::to_string(
		std::chrono::system_clock::now().time_since_epoch().count());
	for (const auto tail : { "", "-wal", "-shm" }) {
		auto error = std::error_code();
		if (*tail && !std::filesystem::exists(path + tail, error)) {
			continue;
		}
		if (!std::filesystem::copy_file(path + tail, path + suffix + tail, error)) {
			_log("Memo backup failed: " + error.message());
		}
	}
	sqlite3_close(_db);
	_db = nullptr;
}

std::vector<Record> Store::browse(
		Id account, Id peer, const Record &before, int limit) {
	auto result = std::vector<Record>();
	if (!_db || limit <= 0) {
		return result;
	}
	const auto stmt = statement(peer
		? "SELECT peer,mid,stamp,payload FROM messages WHERE account=?1 AND peer=?2"
			" AND (stamp,mid)<(?3,?5) ORDER BY stamp DESC,mid DESC LIMIT ?6"
		: "SELECT peer,mid,stamp,payload FROM messages WHERE account=?1"
			" AND (stamp,peer,mid)<(?3,?4,?5) ORDER BY stamp DESC,peer DESC,mid DESC LIMIT ?6");
	if (!stmt) {
		return result;
	}
	sqlite3_bind_int64(stmt, 1, account);
	sqlite3_bind_int64(stmt, 2, peer);
	sqlite3_bind_int64(stmt, 3, before.key.message ? before.date : INT64_MAX);
	sqlite3_bind_int64(stmt, 4, before.key.peer);
	sqlite3_bind_int64(stmt, 5, before.key.message);
	sqlite3_bind_int(stmt, 6, limit);
	auto status = SQLITE_OK;
	while ((status = sqlite3_step(stmt)) == SQLITE_ROW) {
		const auto text = sqlite3_column_text(stmt, 3);
		result.push_back({
			{ account, sqlite3_column_int64(stmt, 0), sqlite3_column_int64(stmt, 1) },
			sqlite3_column_int64(stmt, 2),
			text ? std::string(reinterpret_cast<const char*>(text),
				sqlite3_column_bytes(stmt, 3)) : std::string(),
		});
	}
	if (status != SQLITE_DONE) {
		_log(sqlite3_errmsg(_db));
	}
	sqlite3_reset(stmt);
	return result;
}

Id Store::archiveBytes(Id account) {
	if (!_db) {
		return -1;
	}
	const auto stmt = statement(
		"SELECT coalesce((SELECT sum(length(payload)) FROM messages WHERE account=?1),0)"
		" + coalesce((SELECT sum(length(payload)) FROM post_comments WHERE account=?1),0)"
		" + coalesce((SELECT sum(length(payload)) FROM edits WHERE account=?1),0)");
	if (!stmt) {
		return -1;
	}
	sqlite3_bind_int64(stmt, 1, account);
	const auto bytes = (sqlite3_step(stmt) == SQLITE_ROW)
		? sqlite3_column_int64(stmt, 0) : -1;
	sqlite3_reset(stmt);
	return bytes;
}

bool Store::clearArchive(Id account) {
	if (!_db || !execute("BEGIN IMMEDIATE")) {
		return false;
	}
	for (const auto sql : { "DELETE FROM messages WHERE account=?",
			"DELETE FROM post_comments WHERE account=?", "DELETE FROM edits WHERE account=?" }) {
		const auto stmt = statement(sql);
		if (!stmt || sqlite3_bind_int64(stmt, 1, account) != SQLITE_OK
			|| sqlite3_step(stmt) != SQLITE_DONE) {
			execute("ROLLBACK");
			return false;
		}
		sqlite3_reset(stmt);
	}
	if (execute("COMMIT")) {
		return true;
	}
	execute("ROLLBACK");
	return false;
}

Store::~Store() {
	flush();
	for (const auto &entry : _statements) {
		sqlite3_finalize(entry.second);
	}
	sqlite3_close(_db);
}

bool Store::ready() const {
	return _db != nullptr;
}

bool Store::execute(const char *sql) {
	if (_db && sqlite3_exec(_db, sql, nullptr, nullptr, nullptr) == SQLITE_OK) {
		return true;
	}
	if (_db) {
		_log(sqlite3_errmsg(_db));
	}
	return false;
}

sqlite3_stmt *Store::statement(const char *sql) {
	auto &stmt = _statements[sql];
	if (!stmt) {
		stmt = Prepare(_db, sql).release();
	} else {
		sqlite3_reset(stmt);
		sqlite3_clear_bindings(stmt);
	}
	return stmt;
}

bool Store::write(const char *sql, const Record &record) {
	if (!_db) {
		return false;
	}
	const auto raw = statement(sql);
	const auto count = raw ? sqlite3_bind_parameter_count(raw) : 0;
	const auto &bytes = record.payload;
	if (Bind(raw, record.key)
		&& (count < 4 || sqlite3_bind_int64(raw, 4, record.date) == SQLITE_OK)
		&& (count < 5 || sqlite3_bind_blob64(raw, 5, bytes.data(), bytes.size(),
			SQLITE_TRANSIENT) == SQLITE_OK)
		&& sqlite3_step(raw) == SQLITE_DONE) {
		return true;
	}
	_log(sqlite3_errmsg(_db));
	return false;
}

bool Store::deleted(const Record &record) {
	return write("INSERT OR IGNORE INTO messages VALUES(?,?,?,?,?)", record);
}

bool Store::updatePayload(const Record &record) {
	return write("UPDATE messages SET payload=?5 WHERE account=?1 AND peer=?2 AND mid=?3 AND stamp=?4", record)
		&& sqlite3_changes(_db) == 1;
}

bool Store::edit(const Record &record) {
	return write("INSERT INTO edits VALUES(?,?,?,?,?)", record);
}

bool Store::cache(const Record &record) {
	if (!_db) {
		return false;
	}
	_pending[record.key] = record;
	return _pending.size() < 256 || flush();
}

bool Store::restore(Key key) {
	if (!_db) {
		return false;
	}
	const auto lookup = statement(
		"SELECT 1 FROM messages WHERE account=? AND peer=? AND mid=?");
	if (!Bind(lookup, key)) {
		_log(sqlite3_errmsg(_db));
		return false;
	}
	const auto status = sqlite3_step(lookup);
	sqlite3_reset(lookup);
	if (status != SQLITE_ROW) {
		if (status != SQLITE_DONE) {
			_log(sqlite3_errmsg(_db));
		}
		return false;
	}
	return write("DELETE FROM messages WHERE account=? AND peer=? AND mid=?",
		{ key, 0, {} }) && sqlite3_changes(_db) > 0;
}

bool Store::flush() {
	if (_pending.empty()) {
		return true;
	}
	if (!execute("BEGIN IMMEDIATE")) {
		return false;
	}
	for (const auto &entry : _pending) {
		if (!write("INSERT OR REPLACE INTO cache VALUES(?,?,?,?,?)", entry.second)) {
			execute("ROLLBACK");
			return false;
		}
	}
	if (!execute("COMMIT")) {
		execute("ROLLBACK");
		return false;
	}
	_pending.clear();
	return true;
}

bool Store::discard(const Key &key) {
	_pending.erase(key);
	return write("DELETE FROM cache WHERE account=? AND peer=? AND mid=?",
		{ key, 0, {} });
}

bool Store::discardDates(Key key, Id from, Id till) {
	if (!flush()) return false;
	key.message = from;
	return write("DELETE FROM cache WHERE account=? AND peer=?"
		" AND stamp BETWEEN ? AND ?", { key, till, {} });
}

bool Store::saveComments(Key post, const std::vector<Record> &comments) {
	if (comments.empty()) return true;
	if (!_db || !execute("BEGIN IMMEDIATE")) return false;
	for (const auto &comment : comments) {
		if (!saveComment(post, comment)) {
			execute("ROLLBACK");
			return false;
		}
	}
	if (execute("COMMIT")) return true;
	execute("ROLLBACK");
	return false;
}

bool Store::saveComment(Key post, const Record &comment) {
	if (!_db || post.account != comment.key.account || post.message <= 0 || comment.key.message <= 0) return false;
	const auto stmt = statement("INSERT INTO post_comments VALUES(?,?,?,?,?,?,?) ON CONFLICT(account,peer,mid,discussion,cid) DO UPDATE SET stamp=excluded.stamp,payload=excluded.payload WHERE stamp<>excluded.stamp OR payload<>excluded.payload");
	return Bind(stmt, post)
		&& sqlite3_bind_int64(stmt, 4, comment.key.peer) == SQLITE_OK
		&& sqlite3_bind_int64(stmt, 5, comment.key.message) == SQLITE_OK
		&& sqlite3_bind_int64(stmt, 6, comment.date) == SQLITE_OK
		&& sqlite3_bind_blob64(stmt, 7, comment.payload.data(), comment.payload.size(), SQLITE_TRANSIENT) == SQLITE_OK
		&& sqlite3_step(stmt) == SQLITE_DONE;
}

std::vector<Record> Store::comments(Key post, Id offset) {
	if (!_db || offset < 0) return {};
	const auto stmt = statement("SELECT discussion,cid,stamp,payload FROM post_comments WHERE account=? AND peer=? AND mid=?"
		" ORDER BY stamp,cid,discussion LIMIT 41 OFFSET ?");
	if (!Bind(stmt, post) || sqlite3_bind_int64(stmt, 4, offset) != SQLITE_OK) return {};
	auto result = std::vector<Record>();
	while (sqlite3_step(stmt) == SQLITE_ROW) {
		const auto data = static_cast<const char*>(sqlite3_column_blob(stmt, 3));
		result.push_back({
			{ post.account, sqlite3_column_int64(stmt, 0), sqlite3_column_int64(stmt, 1) },
			sqlite3_column_int64(stmt, 2),
			std::string(data ? data : "", sqlite3_column_bytes(stmt, 3)),
		});
	}
	sqlite3_reset(stmt);
	return result;
}

bool Store::remove(const Key &key) {
	if (!flush() || !execute("BEGIN IMMEDIATE")) {
		return false;
	}
	const auto row = Record{ key, 0, {} };
	if (discard(key)
		&& write("DELETE FROM post_comments WHERE account=? AND peer=? AND mid=?", row)
		&& write("DELETE FROM messages WHERE account=? AND peer=? AND mid=?", row)
		&& write("DELETE FROM edits WHERE account=? AND peer=? AND mid=?", row)
		&& execute("COMMIT")) {
		return true;
	}
	execute("ROLLBACK");
	return false;
}

std::vector<Record> Store::read(const char *sql, Key first, Id last) {
	if (!_db || first.message > last) {
		return {};
	}
	const auto raw = statement(sql);
	auto result = std::vector<Record>();
	if (Bind(raw, first) && (sqlite3_bind_parameter_count(raw) == 3
		|| sqlite3_bind_int64(raw, 4, last) == SQLITE_OK)) {
		while (true) {
			const auto status = sqlite3_step(raw);
			if (status == SQLITE_DONE) {
				return result;
			} else if (status != SQLITE_ROW) {
				break;
			}
			first.message = sqlite3_column_int64(raw, 0);
			const auto bytes = static_cast<const char*>(sqlite3_column_blob(raw, 2));
			const auto size = sqlite3_column_bytes(raw, 2);
			result.push_back({
				first,
				sqlite3_column_int64(raw, 1),
				std::string(bytes ? bytes : "", size_t(size)),
			});
		}
	}
	_log(sqlite3_errmsg(_db));
	return {};
}

std::vector<Record> Store::byMessage(Id account, Id message) {
	if (!flush()) return {};
	auto result = read("SELECT peer,stamp,payload FROM cache WHERE account=?1"
		" AND mid BETWEEN ?3 AND ?4", { account, 0, message }, message);
	for (auto &row : result) {
		row.key.peer = row.key.message;
		row.key.message = message;
	}
	return result;
}

int Store::versionCount(Key key) {
	if (!_db) return 0;
	const auto query = statement("SELECT count(*) FROM edits WHERE account=? AND peer=? AND mid=?");
	if (!Bind(query, key)) return 0;
	const auto result = (sqlite3_step(query) == SQLITE_ROW) ? sqlite3_column_int(query, 0) : 0;
	sqlite3_reset(query);
	return result;
}

std::vector<Record> Store::versions(Key key) {
	return read("SELECT mid,stamp,payload FROM edits WHERE account=?"
		" AND peer=? AND mid=? ORDER BY rowid", key, key.message);
}

std::vector<Record> Store::page(Key first, Id last) {
	if (first.message == last) {
		return read("SELECT mid,stamp,payload FROM messages WHERE account=?"
			" AND peer=? AND mid=?", first, last);
	}
	return read("SELECT mid,stamp,payload FROM messages WHERE account=?"
		" AND peer=? AND mid BETWEEN ? AND ? ORDER BY stamp,mid", first, last);
}

std::vector<Record> Store::cached(Key first, Id last) {
	if (first.message == last) {
		if (const auto i = _pending.find(first); i != _pending.end()) {
			return { i->second };
		}
	} else if (!flush()) {
		return {};
	}
	return read("SELECT mid,stamp,payload FROM cache WHERE account=?"
		" AND peer=? AND mid BETWEEN ? AND ?", first, last);
}

} // namespace Memo
