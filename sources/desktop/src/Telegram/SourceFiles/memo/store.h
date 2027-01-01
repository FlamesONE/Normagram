#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>
#include <map>
#include <compare>

struct sqlite3;
struct sqlite3_stmt;

namespace Memo {

using Id = std::int64_t;

struct Key {
	Id account = 0;
	Id peer = 0;
	Id message = 0;
	friend auto operator<=>(const Key &, const Key &) = default;
};

struct Record {
	Key key;
	Id date = 0;
	std::string payload;
};

class Store final {
public:
	Store(const std::string &path, std::function<void(std::string)> log);
	Store(const Store &) = delete;
	Store &operator=(const Store &) = delete;
	~Store();

	[[nodiscard]] bool ready() const;
	[[nodiscard]] sqlite3 *connection() const { return _db; }
	[[nodiscard]] std::vector<Record> browse(
		Id account, Id peer, const Record &before, int limit);
	[[nodiscard]] Id archiveBytes(Id account);
	bool clearArchive(Id account);
	bool remove(const Key &key);
	bool saveComment(Key post, const Record &comment);
	bool saveComments(Key post, const std::vector<Record> &comments);
	std::vector<Record> comments(Key post, Id offset = 0);
	bool deleted(const Record &record);
	bool updatePayload(const Record &record);
	bool edit(const Record &record);
	bool flush();
	bool restore(Key key);
	bool cache(const Record &record);
	bool discard(const Key &key);
	[[nodiscard]] std::vector<Record> byMessage(Id account, Id message);
	bool discardDates(Key key, Id from, Id till);
	[[nodiscard]] int versionCount(Key key);
	[[nodiscard]] std::vector<Record> versions(Key key);
	[[nodiscard]] std::vector<Record> page(Key first, Id last);
	[[nodiscard]] std::vector<Record> cached(Key first, Id last);

private:
	bool execute(const char *sql);
	bool write(const char *sql, const Record &record);
	std::vector<Record> read(const char *sql, Key first, Id last);

	sqlite3_stmt *statement(const char *sql);
	std::map<std::string, sqlite3_stmt*> _statements;
	std::map<Key, Record> _pending;
	sqlite3 *_db = nullptr;
	std::function<void(std::string)> _log;

};

} // namespace Memo
