#include "../copy_store.h"
#include <cassert>
#include <filesystem>
#include <iostream>
#include <sys/wait.h>
#include <unistd.h>

using namespace Memo;
using namespace Memo::Copies;

int main() {
	const auto dir = std::filesystem::path("../../out/ReviewProduct") / ("copy-" + std::to_string(getpid()));
	std::filesystem::create_directories(dir);
	const auto file = (dir / "memo.db").string();
	auto calls = 0;
	const auto send = [&] { ++calls; };
	const auto check = [](const Record &r) { return r.payload == "{}"; };
	const auto log = [](const std::string &s) { std::cerr << s << std::endl; };
	auto c = Chat{ 1, -1000000000100LL, "Forum" };
	c.expected = 2;
	const auto one = Record{ { 1, c.peer, 42 }, 12, "{}" };
	auto two = one;
	two.key.message = 43;
	{
		Store db(file, log);
		assert(db.deleted(one));
		assert(!sqlite3_exec(db.connection(), "DROP TABLE chat_copies; DROP TABLE chat_copy_items", nullptr, nullptr, nullptr));
	}
	{
		Store db(file, log);
		Repository repo(db.connection());
		assert(db.page(one.key, 43).size() == 1);
		Transfer secret(repo, c, send);
		assert(!secret.start(true));
		Transfer stop(repo, c, send);
		assert(stop.start(false) && stop.append(one, true));
		stop.stop();
		assert(!stop.complete(check) && !calls);
		Transfer incomplete(repo, c, send);
		assert(incomplete.start(false) && incomplete.append(one, true));
		assert(incomplete.append(one, true) && !incomplete.complete(check) && !calls);
		int approved = 0;
		Transfer mismatch(repo, c, [&] { ++approved; });
		assert(mismatch.start(false) && mismatch.append(one, true));
		mismatch.beginCheck();
		bool more = false;
		assert(mismatch.checkBatch(check, more) && !more);
		assert(!mismatch.finish(true, false) && !approved && mismatch.info.state == "partial");
		assert(mismatch.finish(true, true) && approved == 1);
		assert(!mismatch.finish(true, true) && approved == 1);
		Transfer full(repo, c, send);
		assert(full.start(false));
		assert(!sqlite3_exec(db.connection(), "PRAGMA max_page_count=30", nullptr, nullptr, nullptr));
		auto large = one;
		large.payload.resize(5000000, 'X');
		assert(!full.append(large, true) && sqlite3_errcode(db.connection()) != SQLITE_BUSY);
		assert(!full.complete(check) && !calls);
		Transfer missing(repo, c, send);
		assert(missing.start(false) && missing.append(one, true) && missing.append(two, true));
		missing.missing = 1;
		assert(!missing.complete(check) && !calls);
		assert(missing.complete(check, true) && calls == 1);
		Transfer verify(repo, c, send);
		assert(verify.start(false) && verify.append(one, true) && verify.append(two, true));
		assert(!verify.complete([](const Record &) { return false; }) && calls == 1);
		Transfer changed(repo, c, send);
		assert(changed.start(false) && changed.append(one, true) && changed.append(two, true));
		assert(repo.put({ one.key, one.date, "{\"changed\":true}" }));
		assert(!changed.complete([](const Record &) { return true; }) && calls == 1);
		Transfer ok(repo, c, send);
		assert(ok.start(false) && ok.append(one, true) && ok.append(two, true));
		assert(ok.complete(check) && calls == 2);
		assert(!ok.complete(check) && calls == 2);
		c.peer = 7;
		c.expected = 0;
		c.restricted = true;
		Transfer empty(repo, c, send);
		assert(empty.start(false) && empty.complete(check) && calls == 3);
		assert(repo.list(1).size() == 2 && repo.list(2).empty());
		assert(db.clearArchive(1) && repo.list(1).size() == 2);
	}
	const auto pid = fork();
	assert(pid >= 0);
	if (!pid) {
		Store db(file, log);
		Transfer run(Repository(db.connection()), c, [] { _exit(17); });
		assert(run.start(false));
		_exit(0);
	}
	int status = 0;
	assert(waitpid(pid, &status, 0) == pid && WIFEXITED(status) && !WEXITSTATUS(status));
	Store db(file, log);
	Repository repo(db.connection());
	for (const auto &chat : repo.list(1)) {
		if (chat.peer != 7) continue;
		assert(chat.state == "running" && chat.restricted);
		Transfer resumed(repo, chat, {});
		assert(resumed.start(false) && resumed.complete(check) && calls == 3);
		assert(repo.remove(chat));
	}
	assert(repo.list(1).size() == 1);
	std::filesystem::remove_all(dir);
	std::cout << "PASS migration, account isolation, secret refusal, stop, duplicate, explicit mismatch approval, disk full, missing files, verification failure, success, empty, protected flag, archive clear, process exit, restart without deletion, remove\n";
}
