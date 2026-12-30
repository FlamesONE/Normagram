#pragma once

#include "store.h"
#include <sqlite3.h>
#include <set>
#include <utility>

namespace Memo::Copies {

struct Chat {
	Id account = 0;
	Id peer = 0;
	std::string title;
	Id stamp = 0;
	std::string state = "running";
	std::string mode = "all";
	bool restricted = false;
	Id expected = 0;
	Id cursor = 0;
};

class Query {
public:
	Query(sqlite3 *db, const char *sql, const Chat &chat) {
		if (db && sqlite3_prepare_v2(db, sql, -1, &_stmt, nullptr) == SQLITE_OK) {
			bind(chat.account);
			if (sqlite3_bind_parameter_count(_stmt) >= 2) bind(chat.peer);
		}
	}
	~Query() { sqlite3_finalize(_stmt); }
	Query(const Query&) = delete;
	void bind(Id n) {
		if (_ok) _ok = _stmt && sqlite3_bind_int64(_stmt, ++_index, n) == SQLITE_OK;
	}
	void bind(const std::string &s) {
		if (_ok) _ok = _stmt && sqlite3_bind_text(_stmt, ++_index, s.data(), int(s.size()), SQLITE_TRANSIENT) == SQLITE_OK;
	}
	bool next() {
		_result = (_stmt && _ok) ? sqlite3_step(_stmt) : SQLITE_ERROR;
		return _result == SQLITE_ROW;
	}
	bool done() const { return _result == SQLITE_DONE; }
	Id number(int i) const { return sqlite3_column_int64(_stmt, i); }
	std::string text(int i) const {
		const auto bytes = sqlite3_column_text(_stmt, i);
		return bytes ? reinterpret_cast<const char*>(bytes) : "";
	}
private:
	sqlite3_stmt *_stmt = nullptr;
	int _index = 0;
	int _result = SQLITE_ERROR;
	bool _ok = true;
};

class Repository {
public:
	explicit Repository(sqlite3 *db) : _db(db) {}
	bool save(const Chat &chat) const {
		Query q(_db, "INSERT OR REPLACE INTO chat_copies VALUES(?,?,?,?,?,?,?,?,?)", chat);
		q.bind(chat.title);
		q.bind(chat.stamp);
		q.bind(chat.state);
		q.bind(chat.mode);
		q.bind(chat.restricted);
		q.bind(chat.expected);
		q.bind(chat.cursor);
		return !q.next() && q.done();
	}
	std::vector<Chat> list(Id account) const {
		Chat c;
		c.account = account;
		Query q(_db, "SELECT peer,title,stamp,state,mode,protected,expected,cursor FROM chat_copies WHERE account=? ORDER BY stamp DESC", c);
		auto result = std::vector<Chat>();
		while (q.next()) {
			result.push_back({ account, q.number(0), q.text(1), q.number(2), q.text(3), q.text(4), bool(q.number(5)), q.number(6), q.number(7) });
		}
		return result;
	}
	std::string previous(const Chat &c, Id mid) const {
		Query q(_db, "SELECT payload FROM chat_copy_items WHERE account=? AND peer=? AND mid=?", c);
		q.bind(mid);
		return q.next() ? q.text(0) : std::string();
	}
	bool put(const Record &r) const {
		Chat c;
		c.account = r.key.account;
		c.peer = r.key.peer;
		Query q(_db, "INSERT OR REPLACE INTO chat_copy_items VALUES(?,?,?,?,?)", c);
		q.bind(r.key.message);
		q.bind(r.date);
		q.bind(r.payload);
		return !q.next() && q.done();
	}
	bool batch(const Chat &c, Id &after, const auto &callback, bool &more) const {
		Query q(_db, "SELECT mid,stamp,payload FROM chat_copy_items WHERE account=? AND peer=? AND mid>? ORDER BY mid LIMIT 128", c);
		q.bind(after);
		auto count = 0;
		while (q.next()) {
			after = q.number(0);
			if (!callback(Record{ { c.account, c.peer, after }, q.number(1), q.text(2) })) return false;
			++count;
		}
		more = (count == 128);
		return q.done();
	}
	bool each(const Chat &c, const auto &callback) const {
		Query q(_db, "SELECT mid,stamp,payload FROM chat_copy_items WHERE account=? AND peer=? ORDER BY mid", c);
		while (q.next()) {
			if (!callback(Record{ { c.account, c.peer, q.number(0) }, q.number(1), q.text(2) })) return false;
		}
		return q.done();
	}
	bool remove(const Chat &c) const {
		if (!_db || sqlite3_exec(_db, "BEGIN IMMEDIATE", nullptr, nullptr, nullptr)) return false;
		Query a(_db, "DELETE FROM chat_copy_items WHERE account=? AND peer=?", c);
		Query b(_db, "DELETE FROM chat_copies WHERE account=? AND peer=?", c);
		if (!a.next() && a.done() && !b.next() && b.done()
			&& !sqlite3_exec(_db, "COMMIT", nullptr, nullptr, nullptr)) return true;
		sqlite3_exec(_db, "ROLLBACK", nullptr, nullptr, nullptr);
		return false;
	}
private:
	sqlite3 *_db;
};

class Transfer {
public:
	Transfer(Repository db, Chat chat, std::function<void()> send)
	: info(std::move(chat)), _db(db), _send(std::move(send)) {}
	bool start(bool secret) {
		_active = !secret && info.state == "running" && _db.save(info);
		return _active;
	}
	bool append(const Record &r, bool live) {
		if (!_active || r.key.account != info.account || r.key.peer != info.peer
			|| !_db.put(r)) return stop();
		track(r, live);
		return true;
	}
	void track(const Record &r, bool live) {
		_written[r.key.message] = std::hash<std::string>()(r.payload);
		if (live) received.insert(r.key.message);
		else received.erase(r.key.message);
		_verified = false;
	}
	bool stop() {
		_active = false;
		_send = {};
		info.state = "paused";
		_db.save(info);
		return false;
	}
	void beginCheck() {
		_checked = 0;
		_after = 0;
		_verified = false;
		missing = 0;
	}
	bool checkBatch(const auto &validate, bool &more) {
		if (!_active || !_db.batch(info, _after, [&](const Record &r) {
			if (const auto i = _written.find(r.key.message); i != _written.end()) {
				if (i->second != std::hash<std::string>()(r.payload)) return false;
				++_checked;
			}
			return validate(r);
		}, more)) return stop();
		_verified = !more && _checked == _written.size();
		return more || _verified || stop();
	}
	bool complete(const auto &validate, bool allowMissing = false) {
		if (!_active || info.expected != Id(received.size())) return false;
		const auto absent = missing;
		beginCheck();
		missing = absent;
		auto more = true;
		while (more) if (!checkBatch(validate, more)) return false;
		return finish(false, allowMissing);
	}
	bool finish(bool mismatch, bool approved) {
		if (!_active || !_verified) return false;
		mismatch = mismatch || (info.expected != Id(received.size()));
		info.state = missing ? "missing" : mismatch ? "partial" : "ready";
		if (!_db.save(info)) return stop();
		auto found = false;
		for (const auto &c : _db.list(info.account)) {
			if (c.peer == info.peer && c.state == info.state && c.stamp == info.stamp
				&& c.expected == info.expected && c.restricted == info.restricted) found = true;
		}
		if (!found) return stop();
		if ((missing || (mismatch && _send)) && !approved) return false;
		_active = false;
		if (_send) std::exchange(_send, {})();
		return true;
	}
	Chat info;
	std::set<Id> received;
	int missing = 0;
private:
	Repository _db;
	std::map<Id, size_t> _written;
	std::function<void()> _send;
	Id _after = 0;
	size_t _checked = 0;
	bool _verified = false;
	bool _active = false;
};

} // namespace Memo::Copies
