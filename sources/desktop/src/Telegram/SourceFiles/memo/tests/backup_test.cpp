#include "../backup.h"
#include "../store.h"
#include <cassert>
#include <iostream>
#include <sys/wait.h>
#include <unistd.h>

int main(int argc, char **argv) {
	using namespace Memo;
	using namespace Memo::Backup;
	if (argc == 2) {
		const auto dir = fs::path(argv[1]);
		auto result = Summary();
		Read(dir / "current", dir / "test.normagram", result, dir / "interrupted", [] { _exit(73); });
		return 2;
	}
	char scratch[] = "./backup-test-XXXXXX";
	const auto dir = fs::path(mkdtemp(scratch));
	const auto root = dir / "current";
	const auto source = dir / "source";
	const auto archive = dir / "test.normagram";
	fs::create_directories(root);
	fs::create_directories(source / "media");
	std::ofstream(source / "media/1_2_3.bin") << "test";
	std::ofstream(source / "settings.json") << "skip";
	const auto log = [](std::string) { assert(false); };
	const auto key = Key{1,2,3};
	{
		auto old = Store((root / "memo.db").string(), log);
		auto other = Store((source / "memo.db").string(), log);
		assert(old.deleted({{1,2,4},4,"local"}));
		assert(other.deleted({{1,2,4},4,"overlap"}));
		assert(other.deleted({key,3,"new"}));
		assert(other.edit({key,2,"previous"}));
		assert(old.edit({{1,2,4},2,R"({"text":"a","mediaId":"7","run":"x"})"}));
		assert(other.edit({{1,2,4},2,R"({"text":"a","mediaId":"7","run":"y"})"}));
		assert(other.edit({{1,2,4},2,R"({"text":"b","run":"y"})"}));
	}
	assert(Create(source, archive));
	auto result = Summary();
	assert(Read(root, archive, result));
	assert(result.added == 3 && result.existing == 2 && result.files == 1);
	assert(Create(root, dir / "before.normagram"));
	const auto pid = fork();
	assert(pid >= 0);
	if (!pid) {
		// SQLite logging crashes on macOS between fork and exec.
		execl(argv[0], argv[0], dir.c_str(), nullptr);
		_exit(2);
	}
	int state = 0;
	assert(waitpid(pid, &state, 0) == pid && WIFEXITED(state) && WEXITSTATUS(state) == 73);
	{
		auto db = Store((root / "memo.db").string(), log);
		assert(db.page(key,4).size() == 1 && db.page(key,4).front().payload == "local");
		assert(db.versionCount(key) == 0 && !fs::exists(root / "media/1_2_3.bin"));
	}
	assert(Read(root, archive, result, dir / "stage"));
	assert(Read(root, archive, result, dir / "repeat") && !result.added && !result.files);
	assert(fs::file_size(root / "media/1_2_3.bin") == 4 && !fs::exists(root / "settings.json"));
	assert(Connection(source / "memo.db", SQLITE_OPEN_READWRITE).run("INSERT INTO local_chats VALUES(1,2,'their note',1),(1,9,'far',1)"));
	assert(Connection(root / "memo.db", SQLITE_OPEN_READWRITE).run("INSERT INTO local_chats VALUES(1,2,'my note',0)"));
	std::ofstream(source / "media/1_8_5.bin") << "closed";
	{
		auto db = Store((source / "memo.db").string(), log);
		assert(db.deleted({{1,2,6},6,R"({"text":"p","protected":true})"}));
	}
	std::ofstream(source / "media/1_2_6_edit_a.bin") << "protected";
	const auto closed = std::set<std::string>{ "1_8" };
	assert(Create(source, dir / "open.normagram", &closed));
	assert(Connection(dir / "open.normagram", SQLITE_OPEN_READONLY).number("SELECT count(DISTINCT path) FROM media_chunks") == 1);
	assert(Create(source, dir / "sealed.normagram"));
	assert(Connection(dir / "sealed.normagram", SQLITE_OPEN_READONLY).number("SELECT count(DISTINCT path) FROM media_chunks") == 3);
	assert(Read(root, dir / "open.normagram", result, dir / "locks"));
	assert(Connection(root / "memo.db", SQLITE_OPEN_READONLY).number("SELECT count(*) FROM local_chats WHERE locked=1 AND note IN ('my note','far')") == 2);
	fs::resize_file(archive, 200);
	assert(!Read(root, archive, result, dir / "invalid"));
	assert(Connection(root / "memo.db", SQLITE_OPEN_READONLY).valid());
	fs::remove_all(dir);
	std::cout << "PASS preview, safety copy, interrupted restore, rollback, merge, conflict, media, replay, locks, protected files, corrupt archive\n";
}
