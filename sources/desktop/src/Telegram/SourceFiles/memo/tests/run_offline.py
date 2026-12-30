"""Run from a completed macOS Xcode build. Only the fixture copy is relinked."""

import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

source = Path(__file__).resolve().parents[2]
root = source.parents[1]
out = root / "out"
work = Path(tempfile.mkdtemp(prefix="offline-", dir=out))
manifest = max(
    (out / "build/XCBuildData").glob("*.xcbuilddata/manifest.json"),
    key=lambda path: path.stat().st_mtime,
)
commands = json.loads(manifest.read_text())["commands"]
objects = {}


def run(args, **options):
    result = subprocess.run(args, cwd=root, capture_output=True, text=True, **options)
    if result.returncode:
        for line in result.stderr.splitlines():
            if "API" not in line and ("error: " in line or line.startswith(("FAIL ", "PASS search 50000", "PASS archive 50000")) or (copies and ("Normagram " in line or line.startswith("PASS ")))):
                print(line[:240])
        raise SystemExit(f"{Path(args[0]).name} exited with {result.returncode}")
    return result


def replace(text, original, replacement):
    if text.count(original) != 1:
        raise SystemExit(f"Expected one occurrence of {original}")
    return text.replace(original, replacement)


def compile_copy(name, transform):
    spec = next(value for key, value in commands.items()
                if "CompileC " in key and "Telegram.build" in key and f"/{name}.o " in key)
    args = spec["args"].copy()
    index = args.index("-c") + 1
    local = work / f"{name}.cpp"
    local.write_text(transform(Path(args[index]).read_text()))
    args[index] = str(local)
    for index, arg in enumerate(args):
        if arg.endswith((f"/{name}.o", f"/{name}.d", f"/{name}.dia")):
            args[index] = str(work / Path(arg).name)
    objects[f"{name}.o"] = work / f"{name}.o"
    run(args)


copies = bool(os.environ.get("NORMAGRAM_COPY_TEST"))
step3 = bool(os.environ.get("NORMAGRAM_STEP3_TEST"))


def copy_transport(text):
    job = (source / "memo/copy_job.h").read_text()
    start = job.index("_peer->session().api().request(MTPmessages_GetHistory(")
    end = job.index("](const MTPmessages_Messages &result)", start)
    job = job[:start] + "const auto reply = [&" + job[end:]
    end = job.index("}).fail([=]")
    job = job[:end] + (source / "memo/tests/copy_pages.h").read_text() + job[job.index("\n\t}", end):]
    job = replace(job, "return QStorageInfo(Directory()).bytesAvailable();",
                  'return qEnvironmentVariable("COPY_TEST") == u"full" ? 0 : QStorageInfo(Directory()).bytesAvailable();')
    job = replace(job, "if (item) data.insert(u\"scan\"_q, QString::number(info().stamp));",
                  'if (item) data.insert(u"scan"_q, QString::number(info().stamp));\n'
                  'if (qEnvironmentVariable("COPY_TEST") == u"missing" && mid == 2) data.insert(u"file"_q, u"absent.bin"_q);')
    job = replace(job, "private:\n\tChat &info()", "public:\n\tChat &info()")
    library = (source / "memo/copy_library.h").read_text().replace("#pragma once", "")
    library = replace(library, "private:\n\tvoid reset(Data::MessagePosition", "public:\n\tvoid reset(Data::MessagePosition")
    library += (source / "memo/tests/copy_controls.h").read_text()
    text = replace(text, '#include "memo/copy_library.h"', library)
    return replace(text, '#include "memo/copy_job.h"', job.replace("#pragma once", ""))


def trap_requests(text):
    return replace(text, "return _private->sendRequest(", """
        if (qEnvironmentVariableIsSet("COPY_TEST")) {
            const auto rpc = mtpTypeId((*request)[SerializedRequest::kMessageBodyPosition]);
            if (qEnvironmentVariableIsSet("COPY_OPEN")) {
                fprintf(stderr, "RPC transport observed %x\\n", unsigned(rpc));
                switch (rpc) {
                case mtpc_messages_getHistory:
                case mtpc_messages_getMessagesViews:
                case mtpc_messages_setTyping:
                case mtpc_messages_getMessagesReactions:
                case mtpc_messages_sendReaction:
                case mtpc_messages_search:
                    std::_Exit(97);
                }
            }
            switch (rpc) {
            case mtpc_messages_readHistory:
            case mtpc_channels_readHistory:
            case mtpc_messages_readMessageContents:
            case mtpc_channels_readMessageContents:
                if (qEnvironmentVariableIsSet("COPY_LIVE") && !qEnvironmentVariableIsSet("COPY_OPEN")) return;
                std::_Exit(95);
            case mtpc_messages_deleteHistory:
            case mtpc_channels_deleteHistory:
            case mtpc_channels_leaveChannel:
                std::_Exit(95);
            case mtpc_messages_deleteChatUser:
                if (qEnvironmentVariable("COPY_TEST") != u"hidden"
                    || qEnvironmentVariableIsSet("COPY_SENT")) std::_Exit(94);
                qputenv("COPY_SENT", "1");
                return;
            }
        }
        return _private->sendRequest(""")


def bootstrap(text):
    # Release normally compiles out the capture helpers and the test agent.
    capture = (source / "test/test_capture.cpp").read_text()
    grab = capture[capture.index("QImage GrabWidget("):capture.index("QImage GrabRect(")]
    fixture = '#include "memo/tests/offline_fixture.h"\n'
    if copies or step3:
        fixture = (source / "memo/tests/offline_fixture.h").read_text().replace("#pragma once", "")
        fixture = fixture[:fixture.index("inline void Start()")] + """
} // namespace Memo::Fixture
#include "memo/tests/copy_fixture.h"
namespace Memo::Fixture {
""" + fixture[fixture.index("inline void Start()"):]
        fixture = fixture[:fixture.index("\t\tCheck(ImportSettings")] + fixture[fixture.index("const auto window = Core::App().activePrimaryWindow();"):]
        fixture = fixture[:fixture.index("const auto path = root +")] + fixture[fixture.index("const auto author = owner.user(UserId(41002));", fixture.index("inline void Start()")):]
        fixture = fixture[:fixture.index("const auto now =", fixture.index("inline void Start()"))] + """
        ChatCopies(controller, history->peer, root);
    });
}
}
"""
        if step3:
            fixture = fixture.replace("copy_fixture.h", "step3_fixture.h").replace("ChatCopies(controller, history->peer, root)", "Step3(controller, root)")
    return (
        fixture + '#include "ui/ui_utility.h"\n'
        '#include "styles/palette.h"\n'
        "namespace Test {\n" + grab + "}\n" +
        replace(text, "Test::Start();", "QTimer::singleShot(100, [] { Memo::Fixture::Start(); });")
    )


def forbid_views(text):
    for method in ("MTPstories_ReadStories", "MTPstories_IncrementStoryViews"):
        request = "api->request(" + method + "("
        text = replace(text, request, "std::_Exit(96);\n\t" + request)
    return replace(text, "_incognito = value;", """
        if (!value && _incognito
            && (!_markReadPending.empty() || !_incrementViewsPending.empty())) {
            std::_Exit(97);
        }
        _incognito = value;""")


link = next(value for key, value in commands.items()
            if "Ld " in key and "/Normagram.app/Contents/MacOS/Normagram normal" in key)
args = link["args"].copy()
original = Path(args[args.index("-o") + 1]).parents[2]
if not original.is_relative_to(out) or not (original / "Contents/MacOS/Normagram").is_file():
    raise SystemExit("Build Normagram first.")
app = work / "Normagram.app"
binary = app / "Contents/MacOS/Normagram"
shutil.copytree(original, app, symlinks=True)
if step3:
    from concurrent.futures import ThreadPoolExecutor

    def expose_panel(text):
        controls = (source / "memo/panel_tools.h").read_text().replace("#pragma once", "")
        controls = replace(controls, "row->addClickHandler([=] { Jump(c, key); });",
                           'row->setObjectName("hit-" + key); row->addClickHandler([=] { Jump(c, key); });')
        text = replace(text, '#include "memo/panel_tools.h"', controls)
        return text + """
namespace Memo::Fixture {
bool TestVault() {
    const auto tmp = Directory() + u"test-transfer"_q;
    if (!Database().flush() || !Backup::Create(Directory().toStdString(), tmp.toStdString())) return false;
    const auto secret = tmp + u".sealed"_q;
    const auto output = tmp + u".opened"_q;
    auto summary = Backup::Summary();
    return Vault::Transform(tmp, secret, "test", true)
        && !Vault::Transform(secret, output, "wrong", false)
        && !QFileInfo::exists(output)
        && Vault::Transform(secret, output, "test", false)
        && Backup::Read(Directory().toStdString(), output.toStdString(), summary)
        && summary.added == 0 && summary.existing >= 4;
}
void TestPanel(Window::SessionController *c, int index) {
    if (index == 2) return MarkBox(c);
    if (index == 3) return Vault::Schedule(c);
    if (index == 4) return Vault::Check(c);
    if (index == 5) return JumpBox(c);
    if (!index) MenuOrder(c);
    else {
        const auto all = Preset(2);
        if (all.voice || all.round || all.ads || all.premium || all.allChats
            || all.options.value(u"round_light"_q).toBool()
            || all.options.value(u"save_view_once"_q).toBool()) std::_Exit(95);
        Confirm(c, all, "ng_all", true);
    }
}
}
"""

    def expose_notes(text):
        return text + """
namespace Memo::Fixture {
void TestPicture(Window::SessionController *c) {
    const auto h = c->session().data().history(peerFromChat(ChatId(41501)));
    auto ids = MessageIdsList();
    for (auto i = 0; i < 2; ++i) {
        const auto id = MsgId(2100 + i);
        if (!c->session().data().message(h->peer->id, id)) {
            h->makeMessage({ .id = id, .flags = MessageFlag::HasFromId,
                .from = peerFromUser(UserId(41002)), .date = int(QDateTime::currentSecsSinceEpoch()) - i * 60 },
                TextWithEntities{ i ? u"See you at 17:30"_q : u"Field notes"_q }, MTP_messageMediaEmpty());
        }
        ids.emplace_back(h->peer->id, id);
    }
    PictureBox(c, ids);
}
bool TestNotes(Window::SessionController *c) {
    const auto key = Key{ Id(c->session().uniqueId()), Id(peerFromChat(ChatId(41501)).value), 81 };
    const auto note = u"Field notes"_q;
    auto updates = 0;
    auto lifetime = rpl::lifetime();
    ReminderChanges.events() | rpl::on_next([&] { ++updates; }, lifetime);
    if (HasReminders(key.account) || !WriteNote(key, note) || LocalNote(key) != note
        || !LocalNote({key.account + 1, key.peer, key.message}).isEmpty()
        || !WriteNote(key, {}, 2000000000) || LocalNote(key) != note
        || !HasReminders(key.account) || HasReminders(key.account + 1) || updates != 1
        || !WriteNote(key, {}, 0) || LocalNote(key) != note
        || HasReminders(key.account) || updates != 2
        || !WriteNote(key, {}) || !LocalNote(key).isEmpty()) return false;
    Remind(c, key);
    return true;
}
}
"""

    with ThreadPoolExecutor(max_workers=3) as pool:
        jobs = [pool.submit(compile_copy, name, fn) for name, fn in (
            ("application", bootstrap), ("panel", expose_panel), ("menu", expose_notes))]
        for job in jobs:
            job.result()
elif copies:
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=3) as pool:
        jobs = [pool.submit(compile_copy, name, fn) for name, fn in (
            ("application", bootstrap), ("media", copy_transport), ("mtp_instance", trap_requests))]
        for job in jobs:
            job.result()
else:
    compile_copy("application", bootstrap)
    compile_copy("data_stories", forbid_views)
index = args.index("-filelist") + 1
inputs = Path(args[index]).read_text().splitlines()
filelist = work / "inputs.list"
filelist.write_text("".join(str(objects.get(Path(item).name, item)) + "\n" for item in inputs))
args[index] = str(filelist)
args[args.index("-o") + 1] = str(binary)
for index, arg in enumerate(args):
    if arg.endswith("_dependency_info.dat"):
        args[index] = str(work / "deps.dat")
run(args)
run(["codesign", "--force", "--sign", "-", "--deep", str(app)])
home = work / "home"
home.mkdir()
folder = home / "Library/Application Support/Normagram"
profile = (
    "(version 1)(allow default)(deny network-outbound (remote ip))"
    "(deny network-inbound (local ip))"
    f'(deny file-write* (subpath "{Path.home()}/Library"))'
    f'(deny file-read* (subpath "{Path.home()}/Library/Application Support"))'
)
result = run(
    ["sandbox-exec", "-p", profile, str(binary), "-noupdate"],
    env=dict(os.environ, HOME=str(home), CFFIXED_USER_HOME=str(home),
             TMPDIR=str(home), NORMAGRAM_FIXTURE=str(folder)),
    timeout=150,
)
for line in result.stderr.splitlines():
    if line.startswith(("PASS ", "RPC ")):
        print(line)
if step3:
    for shot in folder.glob("step3-*.png"):
        shutil.copy(shot, work)
    print(work)
    raise SystemExit(0)
if copies:
    for kind in ("prompt", "library", "chat", "live"):
        for theme in ("light", "dark"):
            shutil.copy(folder / f"copy-{kind}-{theme}.png", work)
    for shot in folder.glob("copy-extra-*.png"):
        shutil.copy(shot, work)
    print(work)
    raise SystemExit(0)
for name in ("light", "dark", "versions-light", "versions-dark", "details", "menu", "home", "archive", "ghost", "filters", "chats", "story", "deleted-light", "deleted-dark", "filtered-light", "filtered-dark", "empty-light", "empty-dark", "search-dark", "search-light", "search-global", "ghost-panel", "preview", "forum", "large-search", "large-archive"):
    shutil.copy(folder / f"{name}.png", work)
print(work)
