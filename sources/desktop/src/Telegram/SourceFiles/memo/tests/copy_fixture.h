#pragma once
#include "mach-o/dyld.h"
#include "memo/copies.h"
#include "memo/copy_store.h"
#include "apiwrap.h"
#include <execinfo.h>
#include <csignal>

namespace Memo::Copies {
void TestControl(PeerData *peer, QString mode);
void TestRead(Window::SessionController *controller, Chat chat);
bool TestExport(Chat c, QString root);
bool TestSection(int step, Fn<void()> capture = nullptr);
void TestLarge(Chat c, Fn<void()> done);
} // namespace Memo::Copies

namespace Memo::Fixture {

inline void ChatCopies(Window::SessionController *c, PeerData *peer, QString root) {
	for (const auto sig : { SIGTRAP, SIGABRT, SIGSEGV, SIGILL }) signal(sig, [](int) {
		fprintf(stderr, "PASS image %p\n", _dyld_get_image_header(0));
		void *stack[32];
		backtrace_symbols_fd(stack, backtrace(stack, 32), 2);
		std::_Exit(99);
	});
	using namespace Copies;
	const auto session = &c->session();
	const auto db = Repository(Database().connection());
	const auto account = Id(session->uniqueId());
	const auto window = Core::App().activePrimaryWindow()->widget();
	window->resize(590, 760);
	Check(ImportSettings(R"({"save_deleted":true})") && !Default(), "legacy settings");
	Check(ImportSettings(R"({"save_chat_on_delete":"always"})") && Default(), "save always");
	Check(!ImportSettings(R"({"save_chat_on_delete":"invalid"})") && Default(), "reject invalid");
	const auto shot = [=](QString name) {
		const auto suffix = Window::Theme::IsNightMode() ? u"-dark"_q : u"-light"_q;
		Check(Test::GrabWidget(window).save(root + '/' + name + suffix + u".png"_q), "capture");
	};
	const auto remove = [=] { session->api().deleteConversation(peer, false); };
	const auto first = [=] { return db.list(account).at(0); };
	const auto clear = [=] {
		for (const auto &chat : db.list(account)) Check(db.remove(chat), "reset fixture");
	};
	const auto run = [=](const char *mode, bool deleting = true) {
		qputenv("COPY_TEST", mode);
		Begin(peer, deleting ? Fn<void()>(remove) : nullptr);
		TestControl(peer, u"start"_q);
	};
	qputenv("COPY_TEST", "stop");
	Begin(peer, remove, true);
	QTimer::singleShot(450, [=] {
		shot(u"copy-prompt"_q);
		TestControl(peer, u"start"_q);
		TestControl(peer, u"stop"_q);
		Check(first().state == "paused" && first().cursor == 3, "stopped at committed cursor 3");
		run("resume", false);
		Check(first().state == "ready" && first().expected == 5, "resume from middle then catch up");
		clear();
		for (const auto mode : { "new", "hole", "deleted", "inexact" }) {
			run(mode, false);
			const auto chat = first();
			const auto name = QString::fromLatin1(mode);
			Check(chat.state == (name == u"inexact" ? "partial" : "ready"), mode);
			if (name == u"deleted") Check(Decode({ {}, 0, db.previous(chat, 3) }).value(u"deleted"_q).toBool(), "deleted row retained");
			if (name == u"new") Check(!db.previous(chat, 5).empty(), "new head copied");
			clear();
		}
		for (const auto mode : { "stream", "wrong", "missing", "full" }) {
			qputenv("COPY_TEST", mode);
			Begin(peer, remove);
			TestControl(peer, u"start"_q);
			const auto name = QString::fromLatin1(mode);
			Check(!qEnvironmentVariableIsSet("COPY_SENT"), mode);
			if (name == u"wrong") Check(first().expected == 7 && first().state == "partial", "count +3 awaits approval");
			if (name == u"stream") Check(first().state == "paused", "bounded catch-up");
			if (name == u"missing") Check(first().state == "missing", "file not downloaded");
			TestControl(peer, u"close"_q);
			clear();
		}
		const auto key = Identity(session->data().history(peer), MsgId(2));
		const auto token = u"89264b10-3d54-421b-a30c-1349f2f27e88"_q;
		const auto source = EditPath(key, token);
		Check(QDir().mkpath(QFileInfo(source).absolutePath()), "edit media directory");
		auto file = QFile(source);
		Check(file.open(QIODevice::WriteOnly) && file.write("version") == 7, "seed edit bytes");
		file.close();
		Check(Database().edit({ key, 30, R"({"text":"v1","editFile":"89264b10-3d54-421b-a30c-1349f2f27e88","bytes":"7","filename":"note.txt"})" }), "seed edit");
		run("hidden");
	});
	QTimer::singleShot(1500, [=] {
		Check(first().state == "ready" && qEnvironmentVariable("COPY_SENT") == u"1", "hidden window verified before delete RPC");
		const auto edit = Decode({ {}, 0, db.previous(first(), 2) }).value(u"versions"_q).toArray().first().toObject();
		auto saved = QFile(Directory() + u"chat_copies/%1/%2/"_q.arg(account).arg(first().peer) + edit.value(u"file"_q).toString());
		const auto original = EditPath(Identity(session->data().history(peer), MsgId(2)),
			u"89264b10-3d54-421b-a30c-1349f2f27e88"_q);
		auto changed = QFile(original);
		Check(changed.open(QIODevice::WriteOnly) && changed.write("changed") == 7, "change original");
		changed.close();
		Check(saved.open(QIODevice::ReadOnly) && saved.readAll() == "version", "old edit attachment copied");
		Check(TestExport(first(), root), "HTML and JSON export");
		Check(QFileInfo(root + u"/chat.json.files/2-edit-0.bin"_q).size() == 7, "edit attachment exported");
		auto json = QFile(root + u"/chat.json"_q);
		Check(json.open(QIODevice::ReadOnly) && !json.readAll().contains("native"), "portable export");
		const auto chat = first();
		auto old = Decode({ {}, 0, db.previous(chat, 2) });
		Check(old.contains(u"native"_q), "local snapshot");
		old.remove(u"native"_q);
		old.remove(u"native_layer"_q);
		const auto history = session->data().history(peer);
		for (auto i = 1; i <= 4; ++i) {
			const auto item = session->data().message(peer->id, MsgId(i));
			Check(item != nullptr, "live item");
			Check(item->mainView() != nullptr, "live history view");
			if (i == 2) Check(db.put({ { account, chat.peer, 2 }, item->date(),
				QJsonDocument(old).toJson(QJsonDocument::Compact).toStdString() }), "legacy row");
		}
		history->addOlderSlice({});
		history->addNewerSlice({});
		qputenv("COPY_LIVE", "1");
		c->showPeerHistory(history, Window::SectionShow::Way::ClearStack, ShowAtTheEndMsgId);
	});
	QTimer::singleShot(2400, [=] {
		shot(u"copy-live"_q);
		Library(c);
	});
	QTimer::singleShot(3300, [=] {
		shot(u"copy-library"_q);
		qputenv("COPY_OPEN", "1");
		TestRead(c, first());
	});
	QTimer::singleShot(3800, [=] {
		shot(u"copy-chat"_q);
		qunsetenv("COPY_OPEN");
		Check(session->data().history(peer)->lastMessage() == session->data().message(peer->id, MsgId(4)), "live last message preserved");
		c->showBackFromStack();
		Core::App().settings().setSystemDarkModeEnabled(false);
		Window::Theme::ToggleNightMode();
		Window::Theme::KeepApplied();
	});
	QTimer::singleShot(4950, [=] {
		shot(u"copy-live"_q);
		qputenv("COPY_TEST", "stop");
		Begin(peer, remove, true);
	});
	QTimer::singleShot(5450, [=] {
		shot(u"copy-prompt"_q);
		TestControl(peer, u"close"_q);
		Library(c);
	});
	QTimer::singleShot(6000, [=] {
		shot(u"copy-library"_q);
		qputenv("COPY_OPEN", "1");
		TestRead(c, first());
	});
	QTimer::singleShot(6700, [=] {
		shot(u"copy-chat"_q);
		Check(TestSection(1), "native and legacy rows isolated");
		const auto timer = new QTimer(window);
		const auto step = std::make_shared<int>(2);
		const auto deadline = crl::now() + 3500;
		QObject::connect(timer, &QTimer::timeout, window, [=] {
			if (crl::now() >= deadline) Check(false, "filter timeout");
			if (!TestSection(*step, [=] { shot(*step == 2 ? u"copy-extra-search"_q : u"copy-extra-media"_q); })) return;
			if (*step == 2) {
				fprintf(stderr, "PASS offline search\n");
				++*step;
			} else {
				fprintf(stderr, "PASS offline media tab\n");
				timer->stop();
				timer->deleteLater();
			}
		});
		timer->start(350);
	});
	QTimer::singleShot(10800, [=] {
		shot(u"copy-extra-calendar"_q);
		window->ui_hideSettingsAndLayer(anim::type::instant);
		qunsetenv("COPY_OPEN");
		Check(session->data().history(peer)->lastMessage() == session->data().message(peer->id, MsgId(4)), "live last message preserved");
		c->showBackFromStack();
		qunsetenv("COPY_LIVE");
		clear();
		peer->asChat()->addFlags(ChatDataFlag::NoForwards);
		run("protected", false);
		Check(!Decode({ {}, 0, db.previous(first(), 2) }).contains(u"native"_q), "protected snapshot excluded");
		Check(first().restricted && first().mode == "text" && !TestExport(first(), root), "protected text only, export refused");
		clear();
		const auto channel = session->data().channel(ChannelId(41520));
		channel->addFlags(ChannelDataFlag::Megagroup | ChannelDataFlag::Forum);
		channel->setLoadedStatus(PeerData::LoadedStatus::Full);
		Begin(channel);
		TestControl(channel, u"start"_q);
		Check(first().peer == -1000000041520LL && first().state == "ready", "forum");
		clear();
		run("empty", false);
		Check(first().expected == 0 && first().state == "ready", "empty");
		auto chat = first();
		chat.state = "running";
		Check(db.save(chat), "resume marker");
		Resume(session);
	});
	QTimer::singleShot(15400, [=] {
		Check(first().state == "ready" && qEnvironmentVariable("COPY_SENT") == u"1", "restart without extra delete or read");
		auto chat = first();
		chat.expected = 50000;
		chat.state = "running";
		Transfer transfer(db, chat, {});
		Check(transfer.start(false), "begin 50000 rows");
		Check(!sqlite3_exec(Database().connection(), "BEGIN", nullptr, nullptr, nullptr), "begin seed");
		for (int i = 1; i <= 50000; ++i) {
			if (!transfer.append({ { account, chat.peer, i }, i, R"({"text":"Long archive test","name":"Alex"})" }, true)) std::_Exit(88);
		}
		Check(!sqlite3_exec(Database().connection(), "COMMIT", nullptr, nullptr, nullptr), "end seed");
		transfer.beginCheck();
		auto more = true;
		auto total = QElapsedTimer();
		total.start();
		auto worst = qint64(0);
		while (more) {
			const auto start = total.nsecsElapsed();
			if (!transfer.checkBatch([](const Record &r) { return !Decode(r).isEmpty(); }, more)) std::_Exit(87);
			worst = std::max(worst, total.nsecsElapsed() - start);
		}
		Check(transfer.finish(false, false), "readback 50000");
		fprintf(stderr, "PASS verify 50000 rows %lld ms max chunk %lld us\n", (long long)total.elapsed(), (long long)(worst / 1000));
		TestLarge(chat, [] { std::_Exit(0); });
	});
}

} // namespace Memo::Fixture
