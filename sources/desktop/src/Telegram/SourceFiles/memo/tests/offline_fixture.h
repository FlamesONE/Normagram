#pragma once
#include "memo/story_mode.h"
#include "QtCore/QElapsedTimer"
#include "history/view/controls/history_view_compose_search.h"
#include "memo/rules.h"
#include "memo/ghost_controls.h"
#include "memo/sticker_log.h"
#include "memo/search.h"
#include "dialogs/dialogs_inner_widget.h"
#include "history/history_item_components.h"
#include "history/view/history_view_element.h"
#include "memo/author.h"
#include "data/data_document_media.h"
#include "memo/once.h"
#include "memo/catalog.h"
#include <QtWidgets/QListWidget>
#include <QtWidgets/QLineEdit>

#include <QtCore/QBuffer>

#include "history/history_item_edition.h"
#include "data/data_photo.h"
#include "data/data_photo_media.h"

#include "api/api_updates.h"
#include "data/data_channel.h"
#include "memo/reconciliation.h"

#include "memo/strings.h"
#include "memo/menu.h"
#include "base/unixtime.h"
#include "core/application.h"
#include "core/core_settings.h"
#include "data/data_chat.h"
#include "data/data_document.h"
#include "data/data_media_types.h"
#include "data/data_session.h"
#include "data/data_story.h"
#include "data/data_user.h"
#include "history/history.h"
#include "history/history_item.h"
#include "lang/lang_instance.h"
#include "main/main_account.h"
#include "main/main_session.h"
#include "main/main_session_settings.h"
#include "mainwindow.h"
#include "media/view/media_view_open_common.h"
#include "memo/ghost.h"
#include "memo/media.h"
#include "memo/panel.h"
#include "memo/timeline.h"
#include "settings/settings_builder.h"
#include "test/test_capture.h"
#include "window/themes/window_theme.h"
#include "window/window_controller.h"
#include "window/window_session_controller.h"

#include <QtCore/QDir>
#include <QtCore/QJsonArray>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonObject>
#include <QtCore/QTimer>
#include <QtGui/QPainter>

namespace Memo::Fixture {

inline void Check(bool ok, const char *name) {
	fprintf(stderr, "%s %s\n", ok ? "PASS" : "FAIL", name);
	fflush(stderr);
	if (!ok) {
		std::_Exit(2);
	}
}

struct Differences {
	static void Run(Main::Session &session, PeerId author, int now) {
		auto &owner = session.data();
		auto &updates = session.updates();
		const auto first = owner.history(peerFromChat(ChatId(41504)));
		const auto second = owner.history(peerFromChat(ChatId(41505)));
		const auto channel = owner.channel(ChannelId(41506));
		channel->setLoadedStatus(PeerData::LoadedStatus::Full);
		const auto broadcast = owner.history(channel);
		const auto seed = [&](History *history, int id, int seen, bool loaded) {
			if (loaded) {
				const auto item = history->makeMessage({
					.id = MsgId(id),
					.flags = MessageFlag::HasFromId,
					.from = author,
					.date = now - 100,
				}, TextWithEntities{ u"Observed"_q }, MTP_messageMediaEmpty());
				Check(owner.message(history->peer->id, MsgId(id)) == item, "registered message");
			}
			const auto data = QJsonObject{ { u"lastSeenAt"_q, seen } };
			Check(Database().cache({ Identity(history, MsgId(id)), now - 100,
				QJsonDocument(data).toJson().toStdString() }), "difference cache");
		};
		const auto check = [&](History *history, int id, int lower, const char *label) {
			const auto rows = Database().page(Identity(history, MsgId(id)), id);
			Check(rows.size() == 1, "difference archived");
			const auto data = Decode(rows.front());
			Check(data.value(u"deletedHow"_q).toString() == (lower ? u"found"_q : u"live"_q)
				&& data.value(u"deletedAfter"_q).toInt() == lower, label);
		};
		seed(first, 101, now - 80, true);
		seed(second, 102, now - 20, false);
		seed(broadcast, 103, now - 75, true);
		seed(first, 104, now - 60, false);
		seed(broadcast, 105, now - 60, false);
		const auto date = QScopedValueRollback<int32>(updates._updatesDate, now - 40);
		const auto remove = [](int id) {
			return MTP_updateDeleteMessages(MTP_vector<MTPint>({ MTP_int(id) }), MTP_int(1), MTP_int(1));
		};
		const auto removeChannel = [&](int id) {
			return MTP_updateDeleteChannelMessages(MTP_long(41506),
				MTP_vector<MTPint>({ MTP_int(id) }), MTP_int(1), MTP_int(1));
		};
		updates.feedDifference({}, {}, {}, MTP_vector<MTPUpdate>({
			MTP_updateDeleteMessages(MTP_vector<MTPint>({ MTP_int(101), MTP_int(102) }),
				MTP_int(1), MTP_int(1)) }), nullptr);
		check(first, 101, now - 40, "difference uses prior state");
		check(second, 102, now - 20, "second chat uses later observation");
		updates.applyUpdateNoPtsCheck(remove(104));
		check(first, 104, 0, "live after difference");
		const auto diff = MTP_updates_channelDifference(MTP_flags(0), MTP_int(1), {}, {}, {},
			MTP_vector<MTPUpdate>({ removeChannel(103) }), {}, {});
		updates.feedChannelDifference(channel, diff.c_updates_channelDifference());
		check(broadcast, 103, now - 75, "channel ignores global date");
		updates.applyUpdateNoPtsCheck(removeChannel(105));
		check(broadcast, 105, 0, "live after channel difference");
		Check(!Reconciliation::active(), "difference scope restored");
		const auto outer = Reconciliation(now - 40);
		{
			const auto inner = Reconciliation();
			Check(Reconciliation::active() && !Reconciliation::stateDate(), "nested channel scope");
		}
		Check(Reconciliation::stateDate() == now - 40, "nested prior date restored");
	}
};

inline void EditChecks(History *history, PeerId from, int now) {
	auto settings = Preferences();
	settings.saveDeleted = false;
	Check(SaveSettings(settings), "edit only mode");
	const auto photo = [&](int id) {
		return MTP_messageMediaPhoto(MTP_flags(MTPDmessageMediaPhoto::Flag::f_photo),
			MTP_photo(MTP_flags(0), MTP_long(id), MTP_long(1), {}, MTP_int(now - 300),
				MTP_vector<MTPPhotoSize>({ MTP_photoSize(MTP_string("x"), MTP_int(160),
					MTP_int(100), MTP_int(1024)) }), {}, MTP_int(2)), {}, {});
	};
	const auto first = photo(70101);
	const auto second = MTPMessageMedia(photo(70102));
	const auto item = history->makeMessage({
		.id = MsgId(111),
		.flags = MessageFlag::HasFromId,
		.from = from,
		.date = now - 300,
	}, TextWithEntities(), first);
	const auto key = Identity(history, item->id);
	const auto load = [&](int id, QColor color) {
		const auto view = history->owner().photo(id)->createMediaView();
		auto image = QImage(160, 100, QImage::Format_RGB32);
		image.fill(color);
		const auto size = Data::PhotoSize::Large;
		view->set(size, size, image, {});
		return view;
	};
	const auto original = load(70101, Qt::red);
	Remember(item, true);
	const auto cached = Database().cached(key, key.message);
	Check(!cached.empty(), "cache with deletion history off");
	const auto edit = [&](QString text, int date) {
		auto edition = HistoryMessageEdition();
		edition.textWithEntities = TextWithEntities{ text };
		edition.mtpMedia = &second;
		edition.editDate = date;
		item->applyEdition(std::move(edition));
	};
	edit({}, now - 150);
	Check(Database().versions(key).size() == 1, "photo replacement without caption");
	const auto replacement = load(70102, Qt::green);
	edit(u"Morning"_q, now - 90);
	edit(u"Morning light"_q, now - 89);
	edit(u"Morning light"_q, now - 89);
	auto metadata = HistoryMessageEdition();
	metadata.mtpMedia = &second;
	metadata.editDate = now - 80;
	metadata.textWithEntities = item->originalText();
	metadata.views = 42;
	BeforeEdit(item, metadata);
	Check(Database().versionCount(key) == 3, "ignore metadata only edit");
	const auto rows = Database().versions(key);
	Check(rows.size() == 3 && Decode(rows.back()).value(u"text"_q).toString() == u"Morning",
		"caption and rapid edits without duplicate");
	Check(Decode(rows[0]).value(u"mediaId"_q).toString() == u"70101"
		&& Decode(rows[1]).value(u"mediaId"_q).toString() == u"70102", "different photo ids");
	const auto path = [&](int index) {
		return EditPath(key, Decode(rows[index]).value(u"editFile"_q).toString());
	};
	QTimer::singleShot(1200, [one = path(0), two = path(1), three = path(2), key] {
		Check(one != two && two != three && one != MediaPath(key)
			&& QImage(one).pixelColor(0, 0).red() > 200 && QImage(two).pixelColor(0, 0).green() > 100
			&& QFileInfo::exists(three), "separate media copies");
	});
	const auto restart = history->makeMessage({
		.id = MsgId(112),
		.flags = MessageFlag::HasFromId,
		.from = from,
		.date = now - 300,
	}, TextWithEntities(), second);
	auto refreshed = HistoryMessageEdition();
	refreshed.mtpMedia = &second;
	refreshed.editDate = now - 70;
	restart->applyEdition(std::move(refreshed));
	auto before = cached.front();
	before.key.message = 112;
	Check(Database().cache(before) && Database().flush(), "seed prior session photo");
	Remember(restart, true);
	Remember(restart, true);
	Check(Database().versions(before.key).size() == 1, "recovered photo replacement");
	Check(SaveSettings(Settings()), "restore deletion history");
}

inline void AuthorChecks(History *history, int now) {
	auto &owner = history->owner();
	const auto user = owner.user(UserId(42001));
	const auto channel = owner.channel(ChannelId(42002));
	const auto deleted = owner.user(UserId(42003));
	const auto legacy = owner.user(UserId(42004));
	deleted->addFlags(UserDataFlag::Deleted);
	Check(user->name().isEmpty() && !user->accessHash() && !owner.messageWithPeer(user->id),
		"unloaded author without live reference");
	const auto add = [&](int id, PeerData *author, QString name, quint64 hash) {
		auto data = QJsonObject{
			{ u"author"_q, QString::number(author->id.value) },
			{ u"name"_q, name },
			{ u"text"_q, u"Profile test"_q },
		};
		if (hash) data.insert(u"authorAccessHash"_q, QString::number(hash));
		if (id == 2) data.insert(u"anonymousRank"_q, true);
		if (id == 4) {
			data.insert(u"forwardName"_q, u"Private source"_q);
			data.insert(u"forwardDate"_q, now - 120);
		}
		Check(Database().deleted({ Identity(history, MsgId(id)), now - 60 + id,
			QJsonDocument(data).toJson().toStdString() }), "insert profile fixture");
	};
	add(1, user, u"Former member"_q, 8765432101ULL);
	add(2, channel, u"Channel"_q, 8765432102ULL);
	add(3, deleted, u"Outdated name"_q, 8765432103ULL);
	add(4, legacy, u"Legacy"_q, 0);
	history->addOlderSlice({});
	history->addNewerSlice({});
	history->checkLocalMessages();
	const auto first = ScrollTarget(history, MsgId(1));
	Check(first && first->displayFrom() == user && user->name() == u"Former member"
		&& user->inputUser().type() == mtpc_inputUser && user->accessHash() == 8765432101ULL,
		"restored former member without group membership");
	Check(first->mainView() && first->mainView()->fromPhotoLink(), "native avatar and author link");
	Check(ReplyTarget(ScrollTarget(history, MsgId(4)), history->peer->id, MsgId(1)) == first,
		"reply resolves to archived target");
	Check(ScrollTarget(history, MsgId(2))->displayFrom() == channel && channel->accessHash() == 8765432102ULL,
		"anonymous channel identity");
	Check(deleted->isInaccessible() && !deleted->accessHash(), "deleted account kept inaccessible");
	const auto hidden = ScrollTarget(history, MsgId(4))->Get<HistoryMessageForwarded>();
	Check(hidden && !hidden->originalSender && hidden->originalHiddenSenderInfo
		&& legacy->name() == u"Legacy" && !legacy->accessHash(), "hidden source and legacy name");
	user->setLoadedStatus(PeerData::LoadedStatus::Full);
	Check(Snapshot(first).value(u"authorAccessHash"_q).toString() == u"8765432101", "snapshot author reference");
}

inline void OnceChecks(History *history, PeerId from, int now) {
	const auto old = Preferences();
	auto options = old;
	Check(!Enabled("save_view_once"), "private media default off");
	const auto sample = [&](int id, int kind, bool out, bool opened) {
		using P = MTPDmessageMediaPhoto::Flag;
		using D = MTPDmessageMediaDocument::Flag;
		using V = MTPDdocumentAttributeVideo::Flag;
		const auto token = 90000 + id;
		auto media = MTPMessageMedia();
		if (!kind) {
			media = MTP_messageMediaPhoto(MTP_flags(P::f_photo | P::f_ttl_seconds),
				MTP_photo(MTP_flags(0), MTP_long(token), MTP_long(1), {}, MTP_int(now - 30),
					MTP_vector<MTPPhotoSize>({ MTP_photoSize(MTP_string("x"), MTP_int(160),
						MTP_int(100), MTP_int(1024)) }), {}, MTP_int(2)), MTP_int(10), {});
		} else {
			auto attrs = QVector<MTPDocumentAttribute>();
			if (kind == 2) {
				attrs.push_back(MTP_documentAttributeAudio(MTP_flags(MTPDdocumentAttributeAudio::Flag::f_voice),
					MTP_int(2), {}, {}, {}));
			} else {
				attrs.push_back(MTP_documentAttributeVideo(MTP_flags(kind == 3 ? V::f_round_message : V()),
					MTP_double(2.), MTP_int(100), MTP_int(100), {}, {}, {}));
			}
			media = MTP_messageMediaDocument(MTP_flags(D::f_document | D::f_ttl_seconds),
				MTP_document(MTP_flags(0), MTP_long(token), MTP_long(1), {}, MTP_int(now - 30),
					MTP_string(kind == 2 ? "audio/ogg" : "video/mp4"), MTP_long(4),
					{}, {}, MTP_int(2), MTP_vector<MTPDocumentAttribute>(attrs)), {}, {}, {}, MTP_int(INT_MAX));
		}
		const auto item = history->makeMessage({
			.id = MsgId(id),
			.flags = MessageFlag::HasFromId | (out ? MessageFlag::Outgoing : MessageFlag::MediaIsUnread),
			.from = out ? history->session().userPeerId() : from,
			.date = now - 30,
		}, TextWithEntities(), media);
		Check(item->media() && item->media()->ttlSeconds(), "timed fixture");
		auto photo = std::shared_ptr<Data::PhotoMedia>();
		auto doc = std::shared_ptr<Data::DocumentMedia>();
		if (!kind) {
			photo = item->media()->photo()->createMediaView();
			auto image = QImage(160, 100, QImage::Format_RGB32);
			image.fill(Qt::green);
			photo->set(Data::PhotoSize::Large, Data::PhotoSize::Large, image, {});
		} else {
			doc = item->media()->document()->createMediaView();
			doc->setBytes("data");
		}
		if (opened) Once::Opened(item);
		item->clearMediaAsExpired();
		Remember(item);
	};
	sample(300, 0, false, true);
	options.options.insert(u"save_view_once"_q, true);
	Check(SaveSettings(options), "private media on");
	sample(301, 0, false, false);
	for (auto kind = 0; kind < 4; ++kind) {
		sample(310 + kind, kind, false, true);
		sample(320 + kind, kind, true, false);
	}
	Check(SaveSettings(old), "restore private media settings");
	QTimer::singleShot(1950, Qt::PreciseTimer, [=] {
		const auto db = Once::Records();
		Check(db != nullptr, "private archive excluded from backup");
		const auto rows = db->page(Identity(history, MsgId(300)), 323);
		Check(rows.size() == 8 && db->page(Identity(history, MsgId(300)), 301).empty(),
			"disabled and unopened absent, both directions saved");
		auto reopened = Store((Directory() + u"private/history.db"_q).toStdString(), [](auto) {});
		Check(reopened.page(Identity(history, MsgId(310)), 323).size() == 8, "private archive reopen");
		Check(Database().page(Identity(history, MsgId(300)), 323).empty(), "private media outside export");
		for (const auto &row : rows) {
			const auto item = ScrollTarget(history, MsgId(row.key.message));
			const auto live = history->owner().message(history->peer->id, MsgId(row.key.message));
			Check(live && !live->media() && Once::Replaced(live), "expired placeholder replaced");
			Remember(live);
			Check(db->page(row.key, row.key.message).front().payload == row.payload, "empty update preserves private copy");
			Check(item && item->media() && item->forbidsSaving() && !item->allowsForward()
				&& !Marked(item) && Once::Retained(item), "restored protected local media");
			const auto data = Decode(row);
			const auto kind = row.key.message % 10;
			Check(data.value(kind == 0 ? u"photo"_q : kind == 1 ? u"video"_q : kind == 2 ? u"voice"_q : u"round"_q).toBool(),
				"retained media kind");
		}
	});
}

inline void Start() {
	const auto root = qEnvironmentVariable("NORMAGRAM_FIXTURE");
	Check(!root.isEmpty() && QDir(cWorkingDir()) == QDir(root), "isolated workdir");
	auto &app = Core::App();
	Check(!app.activeAccount().sessionExists(), "fresh account");
	app.activeAccount().createSession(MTP_user(
		MTP_flags(MTPDuser::Flag::f_self | MTPDuser::Flag::f_first_name),
		MTP_long(41001), {}, MTP_string("Alex"), {}, {}, {}, {}, {}, {},
		{}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}));
	QTimer::singleShot(850, Qt::PreciseTimer, [=] {
		anim::SetDisabled(true);
		if (qEnvironmentVariable("NORMAGRAM_FIXTURE_LANG") == u"ru") {
			Lang::GetInstance().switchToId({ .id = u"ru"_q, .pluralId = u"ru"_q });
		}
		Check(ImportSettings(R"({"ghost":{"ask_before_story":false}})")
			&& Preferences().ghost.stories == StoryMode::Ask, "legacy story default");
		Check(ImportSettings(R"({"ghost":{"ask_before_story":true}})")
			&& Preferences().ghost.stories == StoryMode::Ask, "legacy story prompt");
		Check(ImportSettings(R"({"ghost":{"story_view_mode":"open"}})")
			&& Preferences().ghost.stories == StoryMode::Open, "open preference");
		Check(!ImportSettings(R"({"ghost":{"story_view_mode":"invalid"}})")
			&& Preferences().ghost.stories == StoryMode::Open, "invalid import");
		Check(ImportSettings(R"({"ghost":{"story_view_mode":"incognito"}})")
			&& Preferences().ghost.stories == StoryMode::Incognito, "incognito preference");
		Check(ImportSettings(R"({"ghost":{"send_silently":true}})")
			&& Preferences().ghost.silent == SilentMode::Ghost, "legacy silent setting");
		Check(ImportSettings(R"({"ghost":{"send_silently":true,"silent_mode":"always"},"exclusions":{"1/2":{"read":"never"}},"recent_stickers_limit":0})")
			&& Preferences().ghost.silent == SilentMode::Always, "silent mode priority");
		const auto exported = ExportSettings();
		Check(!exported.contains("send_silently") && ImportSettings(exported)
			&& exported == ExportSettings() && !RecentLimit(), "settings round trip");
		Check(!ImportSettings(R"({"ghost_until":{"global":-1}})") && ExportSettings() == exported, "invalid ghost deadline");
		Check(!ImportSettings(R"({"exclusions":{"1/2":{"read":"bad"}}})")
			&& exported == ExportSettings(), "invalid exception");
		Check(SaveSettings(Settings()), "reset fixture");
		const auto window = Core::App().activePrimaryWindow();
		const auto controller = window->sessionController();
		Check(controller != nullptr, "controller");
		const auto widget = window->widget();
		widget->resize(1060, 970);
		auto &session = controller->session();
		auto &owner = session.data();
		const auto path = root + u"/stickers-test.json"_q;
		auto stickers = StickerLog(path);
		stickers.uses[33][StickerLog::today() - 30] = 100;
		stickers.tags[33] = u"тест"_q;
		stickers.pins = { 33, 34 };
		stickers.local.insert(33);
		stickers.sent(33);
		stickers.sent(33);
		auto loaded = StickerLog(path);
		Check(loaded.count(33) == 2 && loaded.tags[33] == u"тест" && loaded.pins == stickers.pins
			&& loaded.local.contains(33), "sticker window pins tags and local favorite reopen");
		loaded.forget(33);
		Check(StickerLog(path).pins == QList<quint64>{ 34 } && !loaded.count(33), "forget recent sticker");
		loaded.clear();
		Check(StickerLog(path).pins.empty() && StickerLog(path).local.contains(33), "recent clear preserves favorites");
		const auto author = owner.user(UserId(41002));
		author->setName(u"Robin"_q, {}, {}, u"robin"_q);
		author->setLoadedStatus(PeerData::LoadedStatus::Full);
		const auto history = owner.history(peerFromChat(ChatId(41501)));
		history->peer->asChat()->setName(u"Field notes"_q);
		history->peer->setLoadedStatus(PeerData::LoadedStatus::Full);
		const auto now = base::unixtime::now();
		QDir().mkpath(Directory() + u"media"_q);
		const auto extra = owner.history(peerFromChat(ChatId(41502)));
		extra->peer->asChat()->setName(u"Archive tests"_q);
		AuthorChecks(owner.history(peerFromChat(ChatId(41507))), now);
		Differences::Run(session, author->id, now);
		const auto testHistory = owner.history(peerFromChat(ChatId(41503)));
		EditChecks(testHistory, author->id, now);
		const auto archived = [&](int id) {
			const auto rows = Database().page(Identity(testHistory, MsgId(id)), id);
			Check(rows.size() == 1 && rows.front().date == now - 100, "sent date preserved");
			return Decode(rows.front());
		};
		const auto cache = [&](int id, int seen) {
			auto data = QJsonObject{ { u"text"_q, u"Test"_q } };
			if (seen) data.insert(u"lastSeenAt"_q, seen);
			Check(Database().cache({ Identity(testHistory, MsgId(id)), now - 100,
				QJsonDocument(data).toJson().toStdString() }), "cache observation");
		};
		cache(91, now - 30);
		cache(92, 0);
		Reconcile(testHistory, {}, MsgRange(0, ServerMaxMsgId),
			MTP_messages_messages(MTP_vector<MTPMessage>(0), MTP_vector<MTPForumTopic>(0),
				MTP_vector<MTPChat>(0), MTP_vector<MTPUser>(0)));
		const auto found = archived(91);
		Check(found.value(u"deletedHow"_q).toString() == u"found"
			&& found.value(u"deletedAfter"_q).toInt() == now - 30
			&& found.value(u"deletedAt"_q).toInt() >= now, "deletion interval");
		Check(archived(92).value(u"deletedAfter"_q).toInt() == now - 100, "legacy cache lower bound");
		cache(91, now);
		Missing(&session, testHistory->peer->id, { MTP_int(91) });
		Check(archived(91) == found, "duplicate retains first event");
		cache(93, now - 50);
		Missing(&session, testHistory->peer->id, { MTP_int(93) });
		Check(archived(93).value(u"deletedHow"_q).toString() == u"live", "unloaded live deletion");
		for (const auto id : { 94, 95 }) {
			const auto live = testHistory->makeMessage({
				.id = MsgId(id),
				.flags = MessageFlag::HasFromId,
				.from = author->id,
				.date = now - 100,
			}, TextWithEntities{ u"Sample"_q }, MTP_messageMediaEmpty());
			if (id == 94) Capture(live);
			else {
				const auto scope = Reconciliation(now - 10);
				OwnRemoval({ live }, true);
			}
			const auto data = archived(id);
			Check(data.value(u"deletedHow"_q).toString() == u"live"
				&& data.value(u"deletedByMe"_q).toBool() == (id == 95)
				&& data.value(u"deletedAt"_q).toInt() >= now, "live deletion attribution");
			live->destroy();
		}
		OnceChecks(owner.history(peerFromUser(UserId(41007))), author->id, now);
		const auto direct = owner.history(peerFromUser(UserId(41008)));
		for (auto id : { 201, 202, 203 }) {
			Check(Database().cache({ Identity(direct, MsgId(id)), now - 10, R"({"text":"Before clear"})" }),
				"cache before clear");
		}
		RemoteClear(direct, MsgId(202));
		const auto cleared = Database().page(Identity(direct, MsgId(201)), 203);
		Check(cleared.size() == 2 && ranges::count_if(cleared, [](const auto &row) {
			return Decode(row).contains(u"clearedAt"_q);
		}) == 1 && Database().cached(Identity(direct, MsgId(203)), 203).size() == 1,
			"remote clear boundary and unique marker");
		const auto add = [&](int id, QByteArray json) {
			auto data = QJsonDocument::fromJson(json).object();
			if (data.isEmpty()) {
				Check(false, "fixture JSON");
			}
			if (id < 10) {
				data.insert(u"name"_q, data.value(u"out"_q).toBool() ? u"Alex"_q : u"Robin"_q);
				if (id == 2 || id == 3 || id == 6) {
					data.insert(u"deletedHow"_q, u"live"_q);
					data.insert(u"deletedAt"_q, now - 120 + 10 * id);
				}
			}
			if (id == 5) {
				data.insert(u"edited"_q, now - 40);
				data.insert(u"text"_q, u"Встречаемся у моста в семь."_q);
			}
			if (id == 4 || id == 5) {
				data.insert(u"deletedHow"_q, id == 4 ? u"live"_q : u"found"_q);
				data.insert(u"deletedAt"_q, id == 4 ? now - 280 : now - 10);
				if (id == 5) data.insert(u"deletedAfter"_q, now - 25);
				data.insert(u"name"_q, author->name());
				data.insert(u"readByMe"_q, true);
			}
			data.insert(u"author"_q, QString::number(
				data.value(u"out"_q).toBool() ? session.userPeerId().value : author->id.value));
			const auto key = Identity(id < 10 ? history : extra, MsgId(id));
			if (data.contains(u"bytes"_q)) {
				const auto path = MediaPath(key);
				if (data.contains(u"voice"_q)) {
					auto file = QFile(path);
					Check(file.open(QIODevice::WriteOnly) && file.write("fixture") == 7, "voice");
				} else {
					const auto photo = data.contains(u"photo"_q);
					auto img = QImage(photo ? 420 : 256, photo ? 178 : 256,
						QImage::Format_ARGB32_Premultiplied);
					img.fill(Qt::transparent);
					auto p = QPainter(&img);
					p.setRenderHint(QPainter::Antialiasing);
					p.setPen(Qt::NoPen);
					if (photo) {
						p.fillRect(img.rect(), QColor(186, 211, 232));
						p.setBrush(QColor(255, 209, 103));
						p.drawEllipse(258, 24, 83, 83);
						p.setBrush(QColor(77, 120, 119));
						p.drawEllipse(-80, 77, 400, 250);
						p.setBrush(QColor(48, 79, 91));
						p.drawEllipse(138, 112, 410, 200);
					} else {
						p.setBrush(QColor(255, 181, 43));
						p.drawEllipse(20, 20, 216, 216);
						p.setBrush(QColor(70, 46, 41));
						p.drawEllipse(77, 89, 20, 30);
						p.drawEllipse(158, 89, 20, 30);
						p.drawChord(73, 110, 110, 74, 0, -180 * 16);
					}
					p.end();
					Check(img.save(path, photo ? "JPG" : "WEBP"), "media");
				}
			}
			if (id == 5) {
				auto old = QJsonObject{ { u"text"_q, u"Встречаемся у парка в шесть."_q } };
				Check(Database().edit({ key, now - 310, QJsonDocument(old).toJson().toStdString() }),
					"legacy text version");
				auto image = QImage(MediaPath(key));
				auto buffer = QBuffer();
				buffer.open(QIODevice::WriteOnly);
				image.scaledToWidth(160).save(&buffer, "JPEG");
				data.insert(u"thumbnail"_q, QString::fromLatin1(buffer.data().toBase64()));
				buffer.close();
				buffer.buffer().clear();
				buffer.open(QIODevice::WriteOnly);
				image.mirrored(true, false).scaledToWidth(160).save(&buffer, "JPEG");
				old.insert(u"thumbnail"_q, QString::fromLatin1(buffer.data().toBase64()));
				old.insert(u"filename"_q, u"photo.jpg"_q);
				old.insert(u"text"_q, u"Встречаемся у моста в шесть."_q);
				Check(Database().edit({ key, now - 165, QJsonDocument(old).toJson().toStdString() }),
					"prior photo version");
			}
			if (!Database().deleted({ key, now - 360 + 10 * id,
					QJsonDocument(data).toJson().toStdString() })) {
				Check(false, "archive insert");
			}
		};
		add(1, R"({"text":"Коч коч голда, ёлка.","views":0,"rank":"Photographer","boosts":2})");
		add(2, R"({"text":"Look at the hills."})");
		add(3, R"({"text":"I like this one!","out":true})");
		add(4, R"({"filename":"sticker.webp","mime":"image/webp","bytes":"1024","width":256,"height":256})");
		add(5, R"({"photo":true,"bytes":"3000","text":"Sunset"})");
		add(6, R"({"voice":true,"mime":"audio/ogg","bytes":"7","duration":5000,"waveform":"YqarFD7BejqyWi9zpPPPIQs="})");
		add(7, R"({"text":"Meet at six.","edited":1730216400,"out":true})");
		add(11, R"({"filename":"sticker.webm","mime":"video/webm","bytes":"10","sticker":true,"stickerEmoji":"⭐","stickerSetId":"701","stickerSetHash":"304","width":384,"height":512})");
		add(12, R"({"filename":"sticker.tgs","mime":"application/x-tgsticker","bytes":"10"})");
		add(13, R"({"filename":"anim.mp4","mime":"video/mp4","bytes":"10","animated":true,"width":120,"height":100,"spoiler":true})");
		add(14, R"({"filename":"song.mp3","mime":"audio/mpeg","bytes":"10","audio":true,"duration":63000,"performer":"Local band","title":"Summer"})");
		add(15, R"({"text":"Reply","reply":927,"replyPeer":"41002","replyName":"Robin","quote":"At six","buttons":["Accept","Later"],"reactions":[{"emoji":"🔥","count":3}],"viaBotId":"41004","viaBotName":"demo_bot"})");
		add(16, R"({"text":"Channel note","postAuthor":"Alex","views":319,"entities":[[8,0,1,"61234"]]})");
		add(17, R"({"filename":"sticker.webm","mime":"video/webm","bytes":"10"})");
		const auto card = [&](int id, const MTPMessageMedia &media, QString expected) {
			const auto item = extra->makeMessage({
				.id = owner.nextLocalMessageId(),
				.flags = MessageFlag::Local | MessageFlag::HasFromId,
				.from = author->id,
				.date = now,
			}, TextWithEntities(), media);
			const auto snapshot = Snapshot(item);
			Check(snapshot.value(u"preview"_q).toString().contains(expected), "live preview");
			add(id, QJsonDocument(snapshot).toJson());
		};
		card(18, MTP_messageMediaContact(MTP_string("123"), MTP_string("Casey"),
			{}, {}, {}), u"Casey"_q);
		card(19, MTP_messageMediaGeo(MTP_geoPoint(MTP_flags(0),
			MTP_double(12.32), MTP_double(45.45), {}, {})), u"45.45"_q);
		card(20, MTP_messageMediaDice(MTP_flags(0), MTP_int(5), MTP_string("🎲"), {}), u"5"_q);
		card(21, MTP_messageMediaWebPage(MTP_flags(0), MTP_webPage(
			MTP_flags(MTPDwebPage::Flag::f_title), MTP_long(171),
			MTP_string("https://example.org"), MTP_string("example.org"), MTP_int(1),
			{}, {}, MTP_string("Mountains"), {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})),
			u"Mountains"_q);
		card(22, MTP_messageMediaPoll(MTP_flags(0), MTP_poll(MTP_long(415),
			MTP_flags(0), MTP_textWithEntities(MTP_string("Where?"), {}),
			MTP_vector<MTPPollAnswer>({ MTP_pollAnswer(MTP_flags(0),
				MTP_textWithEntities(MTP_string("Beach"), {}), MTP_bytes("b"), {}, {}, {}) }),
			{}, {}, {}, {}), MTP_pollResults(MTP_flags(0), {}, {}, {}, {}, {}, {}), {}),
			u"Beach"_q);
		extra->addOlderSlice({});
		extra->addNewerSlice({});
		extra->checkLocalMessages();
		FoldRuns(extra, true);
		const auto firstFold = ScrollTarget(extra, MsgId(11));
		const auto lastFold = ScrollTarget(extra, MsgId(15));
		Check(firstFold && lastFold && FoldCount(firstFold) >= 5 && FoldCount(lastFold) < 0, "fold deleted run");
		const auto foldLink = FoldLink(firstFold);
		Check(bool(foldLink), "expand link");
		foldLink->onClick({});
		Check(!FoldCount(firstFold) && !FoldCount(lastFold), "expand deleted run");
		const auto roundtrip = [&](int id) {
			const auto restored = ScrollTarget(extra, MsgId(id));
			Check(restored != nullptr, "restore");
			return Snapshot(restored);
		};
		const auto webm = roundtrip(11);
		Check(webm[u"sticker"_q].toBool() && webm[u"width"_q].toInt() == 384
			&& webm[u"stickerEmoji"_q].toString() == u"⭐"
			&& webm[u"stickerSetId"_q].toString() == u"701", "webm set");
		Check(roundtrip(12)[u"sticker"_q].toBool(), "legacy tgs");
		Check(roundtrip(17)[u"sticker"_q].toBool(), "legacy webm");
		const auto animated = roundtrip(13);
		Check(animated[u"animated"_q].toBool() && animated[u"spoiler"_q].toBool(), "GIF spoiler");
		const auto song = roundtrip(14);
		Check(song[u"title"_q].toString() == u"Summer"
			&& song[u"performer"_q].toString() == u"Local band", "song metadata");
		const auto reply = roundtrip(15)[u"text"_q].toString();
		Check(reply.contains(u"At six") && reply.contains(u"Robin") && reply.contains(u"Accept")
			&& reply.contains(u"🔥 3") && reply.contains(u"@demo_bot"), "quote buttons reactions bot");
		const auto note = roundtrip(16);
		Check(note[u"postAuthor"_q].toString() == u"Alex" && note[u"views"_q].toInt() == 319
			&& !note[u"entities"_q].toArray().isEmpty(), "signature views emoji");
		for (auto id = 18; id <= 22; ++id) {
			Check(!roundtrip(id)[u"text"_q].toString().isEmpty(), "local preview");
		}
		history->addOlderSlice({});
		history->addNewerSlice({});
		history->checkLocalMessages();
		const auto token = std::make_shared<int>();
		const auto find = [&](QString text, PeerId from = {}) {
			return Find(Directory() + u"memo.db"_q, {
				.account = Id(session.uniqueId()), .peer = Id(history->peer->id.value),
				.author = Id(from.value), .text = text,
			}, token);
		};
		Check(find(u"кОч"_q).size() == 1 && find(u"ЕЛКА"_q) == find(u"ЁлКа"_q)
			&& find(u"ЕЛКА"_q).size() == 1, "Cyrillic mixed case and yo");
		Check(find(u"коч"_q, author->id).size() == 1 && find(u"Коч"_q, session.userPeerId()).empty(),
			"search author filter");
		Check(find(u"STICKER.WEBP"_q).size() == 1 && find(u"МОСТА"_q).size() == 1
			&& find(u"парка"_q).empty(), "search filename caption and previous version exclusion");
		const auto outside = owner.history(peerFromChat(ChatId(41509)));
		const auto key = Identity(outside, MsgId(73));
		Check(Database().deleted({ key, now - 999, R"({"text":"Off page","author":"42001"})" }), "off page row");
		const auto target = SearchTarget(outside, MsgId(73));
		Check(target && !target->mainView() && SearchId(target).msg == MsgId(73)
			&& !outside->isReadyFor(MsgId(73)), "off page jump requests original anchor");
		outside->addOlderSlice({});
		outside->addNewerSlice({});
		outside->checkLocalMessages();
		Check(outside->isReadyFor(MsgId(73)) && ScrollTarget(outside, MsgId(73)) == target,
			"off page jump resolves after page load");
		controller->showPeerHistory(history, Window::SectionShow::Way::ClearStack, ShowAtTheEndMsgId);
		const auto shot = [=](QString name) {
			Check(Test::GrabWidget(widget).save(root + '/' + name + u".png"_q), "capture");
		};
		const auto entries = ::Settings::Builder::SearchRegistry::Instance().collectAll(&session);
		const auto page = [=](QString id) {
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			for (const auto &entry : entries) {
				if (entry.id == u"normagram/"_q + id) {
					controller->showSettings(entry.section, anim::type::instant);
					return;
				}
			}
			Check(false, "search index");
		};
		QTimer::singleShot(1400, Qt::PreciseTimer, [=] {
			const auto first = ScrollTarget(history, MsgId(1));
			Check(first && !first->hasViews() && !Snapshot(first).contains(u"views"_q), "legacy zero views");
			Check(first && first->fromRank() == u"Photographer"
				&& first->boostsApplied() == 2, "rank and boosts");
			const auto sticker = ScrollTarget(history, MsgId(4));
			Check(sticker && sticker->media() && sticker->media()->document()
				&& sticker->media()->document()->sticker(), "legacy webp");
			Check(DeletionTooltip(first) == Text("deleted_unknown"), "unknown legacy deletion");
			Check(DeletionTooltip(sticker).contains(u"40"_q + Text("elapsed_s")), "live tooltip");
			Check(DeletionTooltip(ScrollTarget(history, MsgId(5))).contains(
				QDateTime::fromSecsSinceEpoch(now - 25).toString(u"HH:mm:ss"_q)), "interval tooltip");
			const auto voice = ScrollTarget(history, MsgId(6));
			Check(voice && voice->media() && voice->media()->document()
				&& voice->media()->document()->voice(), "voice attributes");
			Check(!Snapshot(voice).value(u"waveform"_q).toString().isEmpty(), "voice waveform");
			Check(Snapshot(ScrollTarget(history, MsgId(5))).value(u"photo"_q).toBool(), "photo");
			shot(Window::Theme::IsNightMode() ? u"dark"_q : u"light"_q);
			Check(VersionsLink(ScrollTarget(history, MsgId(5))) != nullptr && !VersionsLink(first),
				"edit link only when versions exist");
			ShowVersions(ScrollTarget(history, MsgId(5)));
		});
		QTimer::singleShot(2050, Qt::PreciseTimer, [=] {
			shot(Window::Theme::IsNightMode() ? u"versions-dark"_q : u"versions-light"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			Core::App().settings().setSystemDarkModeEnabled(false);
			Window::Theme::ToggleNightMode();
			Window::Theme::KeepApplied();
		});
		QTimer::singleShot(3200, Qt::PreciseTimer, [=] {
			shot(Window::Theme::IsNightMode() ? u"dark"_q : u"light"_q);
			ShowVersions(ScrollTarget(history, MsgId(5)));
		});
		QTimer::singleShot(3650, Qt::PreciseTimer, [=] {
			shot(Window::Theme::IsNightMode() ? u"versions-dark"_q : u"versions-light"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			ShowDetails(ScrollTarget(history, MsgId(4)));
		});
		QTimer::singleShot(4000, Qt::PreciseTimer, [=] {
			shot(u"details"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			widget->showMainMenu();
		});
		QTimer::singleShot(4450, Qt::PreciseTimer, [=] {
			shot(u"menu"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			controller->showSettings(PanelId(), anim::type::instant);
		});
		QTimer::singleShot(4900, Qt::PreciseTimer, [=] { shot(u"home"_q); page(u"save_deleted"_q); });
		QTimer::singleShot(5800, Qt::PreciseTimer, [=] { shot(u"archive"_q); page(u"story_view_mode"_q); });
		QTimer::singleShot(6700, Qt::PreciseTimer, [=] { shot(u"ghost"_q); page(u"filters_enabled"_q); });
		QTimer::singleShot(7600, Qt::PreciseTimer, [=] { shot(u"filters"_q); page(u"show_seconds"_q); });
		QTimer::singleShot(8500, Qt::PreciseTimer, [=] {
			shot(u"chats"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			auto &stories = controller->session().data().stories();
			const auto story = stories.applySingle(author->id, MTP_storyItem(
				MTP_flags(0), MTP_int(31), MTP_int(now), {}, {}, MTP_int(now + 3600),
				{}, {}, MTP_messageMediaUnsupported(), {}, {}, {}, {}, {}, {}));
			Check(story != nullptr, "fixture story");
			stories.setIncognito(true);
			stories.markAsRead(story->fullId(), true);
			const auto other = controller->session().data().user(UserId(41003));
			const auto pinned = stories.applySingle(other->id, MTP_storyItem(
				MTP_flags(MTPDstoryItem::Flag::f_pinned), MTP_int(32), MTP_int(now - 1000),
				{}, {}, MTP_int(now - 1), {}, {}, MTP_messageMediaUnsupported(), {}, {}, {}, {}, {}, {}));
			Check(pinned != nullptr, "expired story");
			stories.markAsRead(pinned->fullId(), true);
			stories.setIncognito(false);
			Check(StoryTill(&controller->session(), other->id, 0) == 32, "local profile view");
			Check(StoryTill(&controller->session(), author->id, 0) == 31, "local story read");
			auto request = Media::View::OpenRequest(controller, story, {});
			Check(AskStory(request), "story prompt");
		});
		QTimer::singleShot(9500, Qt::PreciseTimer, [=] {
			shot(u"story"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			auto index = Catalog::Index();
			Catalog::Read(Directory(), controller->session().uniqueId(), index);
			Check(index.ready && !index.rows.empty(), "archive index");
			Check(ranges::any_of(index.rows, [](const auto &row) {
				return row.kind == 4 && row.filename == u"sticker.webp" && !row.thumbnail.isNull();
			}), "archive legacy sticker thumbnail");
			Check(ranges::any_of(index.rows, [](const auto &row) {
				return row.changed && row.revisions.contains(u"парка");
			}), "previous text indexed for edits");
			const auto cancel = std::make_shared<std::atomic<bool>>(false);
			const auto json = root + u"/messages.json"_q;
			const auto html = root + u"/messages.html"_q;
			Check(Catalog::Export(index.rows, json, false, cancel)
				&& Catalog::Export(index.rows, html, true, cancel), "archive exports");
			auto file = QFile(json);
			Check(file.open(QIODevice::ReadOnly)
				&& QJsonDocument::fromJson(file.readAll()).array().size() == int(index.rows.size()), "export JSON");
			for (const auto &path : { json, html }) {
				auto output = QFile(path);
				Check(output.open(QIODevice::ReadOnly) && !output.readAll().contains("8765432101"), "profile hash not exported");
			}
			OpenArchive(controller, history->peer->id.value);
		});
		for (auto pass = 0; pass != 2; ++pass) {
			const auto delay = 10200 + pass * 2500;
			const auto suffix = [=] { return Window::Theme::IsNightMode() ? u"-dark"_q : u"-light"_q; };
			QTimer::singleShot(delay, Qt::PreciseTimer, [=] {
				const auto lists = widget->findChildren<QListWidget*>();
				shot(u"deleted"_q + suffix());
				Check(ranges::any_of(lists, [](auto list) { return !list->isHidden() && list->count() >= 7; }),
					"archive populated");

				for (const auto input : widget->findChildren<QLineEdit*>()) {
					if (!input->isHidden() && input->placeholderText() == Text("search")) {
						input->setText(u"Северное сияние"_q);
					}
				}
			});
			QTimer::singleShot(delay + 600, Qt::PreciseTimer, [=] {
				const auto lists = widget->findChildren<QListWidget*>();
				Check(ranges::none_of(lists, [](auto list) { return !list->isHidden() && list->count() >= 7; }),
					"archive filter empty");
				shot(u"filtered"_q + suffix());
				widget->ui_hideSettingsAndLayer(anim::type::instant);
				if (pass) {
					controller->searchMessages(u"коч"_q, history);
				} else {
					Window::Theme::ToggleNightMode();
					Window::Theme::KeepApplied();
				}
			});
		}
		QTimer::singleShot(12000, Qt::PreciseTimer, [=] { OpenArchive(controller, history->peer->id.value); });
		QTimer::singleShot(14200, Qt::PreciseTimer, [=] {
			auto inner = static_cast<Dialogs::InnerWidget*>(nullptr);
			for (auto child : widget->findChildren<QWidget*>()) {
				if (auto search = dynamic_cast<Dialogs::InnerWidget*>(child); search && search->isVisible()) inner = search;
			}
			Check(inner && inner->accessibilityChildCount() == 1, "offline local result");
			const auto local = inner->accessibilityChildIdentity(0);
			const auto message = [&](int id, int offset, QString text) {
				return history->makeMessage({
					.id = MsgId(id), .flags = MessageFlag::HasFromId,
					.from = author->id, .date = now - offset,
				}, TextWithEntities{ text }, MTP_messageMediaEmpty());
			};
			const auto newer = message(201, 100, u"Коч в пятницу"_q);
			const auto older = message(202, 400, u"Ещё один коч"_q);
			inner->searchReceived({ newer }, nullptr, { .start = true, .peer = true }, 2);
			Check(inner->accessibilityChildCount() == 2 && inner->accessibilityChildIdentity(1) == local,
				"server first page and local hit");
			inner->searchReceived({ newer, older }, nullptr, { .peer = true }, 2);
			Check(inner->accessibilityChildCount() == 3 && inner->accessibilityChildIdentity(1) == local,
				"repeated server hit and second page order");
			const auto next = inner->resolveChatNext({ history, newer->fullId() });
			const auto previous = inner->resolveChatPrevious({ history, older->fullId() });
			Check(next.fullId == FullMsgId(history->peer->id, MsgId(1))
				&& previous.fullId == next.fullId && inner->resolveChatNext(next).fullId == older->fullId(),
				"keyboard navigation across archived hit");
		});
		for (auto pass = 0; pass != 2; ++pass) {
			QTimer::singleShot(14600 + 1100 * pass, Qt::PreciseTimer, [=] {
				shot(Window::Theme::IsNightMode() ? u"search-dark"_q : u"search-light"_q);
				if (pass) controller->searchMessages(u"коч"_q, {});
				else {
					Window::Theme::ToggleNightMode();
					Window::Theme::KeepApplied();
				}
			});
		}
		QTimer::singleShot(16700, Qt::PreciseTimer, [=] {
			shot(u"search-global"_q);
			for (auto child : widget->findChildren<QWidget*>()) {
				if (auto search = dynamic_cast<Dialogs::InnerWidget*>(child); search && search->isVisible()) {
					Check(search->accessibilityChildCount() == 1, "global search offline preview");
				}
			}
			controller->searchMessages({}, {});
			Check(Database().clearArchive(controller->session().uniqueId()), "clear fixture archive");
			QTimer::singleShot(200, [=] { OpenArchive(controller); });
		});
		QTimer::singleShot(17600, Qt::PreciseTimer, [=] {
			shot(Window::Theme::IsNightMode() ? u"empty-dark"_q : u"empty-light"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			Window::Theme::ToggleNightMode();
			Window::Theme::KeepApplied();
		});
		QTimer::singleShot(18800, Qt::PreciseTimer, [=] { OpenArchive(controller); });
		QTimer::singleShot(19500, Qt::PreciseTimer, [=] {
			shot(Window::Theme::IsNightMode() ? u"empty-dark"_q : u"empty-light"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			const auto s = &controller->session();
			const auto until = QDateTime::currentSecsSinceEpoch() + 3600;
			Check(SetGhost(s, true, until) && ImportSettings(ExportSettings()) && Deadline(s) == until
				&& Mode(s).enabled, "timed ghost round trip");
			ViewingStory(s, false);
			Check(!HideStory(s), "explicit ordinary story overrides ghost");
			ViewingStory(s, std::nullopt);
			Check(HideStory(s), "story close restores ghost");
			RecordActivity(s, u"Example"_q);
			Check(!ExportSettings().contains("Example"), "activity stays in memory");
			GhostPanel(controller);
		});
		QTimer::singleShot(20300, Qt::PreciseTimer, [=] {
			shot(u"ghost-panel"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);

			const auto sticker = ScrollTarget(history, MsgId(4));
			if (sticker && sticker->media() && sticker->media()->document()) {
				ConfirmSend(sticker->media()->document(), [] { Check(false, "preview sent"); });
			}
		});
		QTimer::singleShot(21700, Qt::PreciseTimer, [=] {
			Check(SetGhost(&controller->session(), true, QDateTime::currentSecsSinceEpoch() - 1), "ghost past deadline");
			shot(u"preview"_q);
			widget->ui_hideSettingsAndLayer(anim::type::instant);
			auto &s = controller->session();
			const auto channel = s.data().channel(ChannelId(41520));
			channel->addFlags(ChannelDataFlag::Megagroup | ChannelDataFlag::Forum);
			const auto forum = s.data().history(channel);
			Check(forum->isForum(), "forum initialized");
			for (auto topic : { 100, 200 }) {
				const auto json = QStringLiteral(R"({"text":"Тема форума","topic":%1,"author":"41002"})").arg(topic);
				Check(Database().deleted({ Identity(forum, MsgId(topic + 1)), now - 300 + topic,
					json.toUtf8().toStdString() }), "forum row");
			}
			const auto page = new Ui::RpWidget(widget);
			page->resize(370, 600);
			page->setAutoFillBackground(true);
			page->show();
			page->raise();
			const auto narrow = std::make_shared<HistoryView::ComposeSearch>(page, controller, forum);
			const auto found = std::make_shared<bool>(false);
			narrow->activations() | rpl::on_next([=](HistoryView::ComposeSearch::Activation a) {
				*found = Original(a.item) == MsgId(101) && Topic(a.item) == MsgId(100);
			}, narrow->lifetime());
			narrow->setTopMsgId(MsgId(100));
			narrow->setQuery(u"тема"_q);
			QTimer::singleShot(1500, [=]() mutable {
				Check(*found, "narrow compose search selects only the requested forum topic");
				shot(u"forum"_q);
				narrow->hideAnimated();
				page->hide();
			});
		});
		QTimer::singleShot(23700, Qt::PreciseTimer, [=] {
			Check(!Mode(&controller->session()).enabled && !Deadline(&controller->session()), "ghost expired");
			sqlite3 *db = nullptr;
			const auto file = Directory() + u"memo.db"_q;
			Check(sqlite3_open(file.toUtf8().constData(), &db) == SQLITE_OK, "open benchmark fixture");
			const auto sql = uR"(WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<50000)
				INSERT INTO messages SELECT %1,%2,i+1000,i+1700000000,
				'{"text":"Проверка большой базы ' || i || '","author":"41002"}' FROM n)"_q
				.arg(Id(controller->session().uniqueId())).arg(history->peer->id.value);
			Check(sqlite3_exec(db, sql.toUtf8().constData(), nullptr, nullptr, nullptr) == SQLITE_OK,
				"seed 50000 messages");
			sqlite3_close(db);
			const auto generation = std::make_shared<std::shared_ptr<int>>();
			const auto elapsed = std::make_shared<QElapsedTimer>();
			elapsed->start();
			const auto key = Identity(history, MsgId(1));
			Search(*generation, { .account = key.account, .peer = key.peer, .text = u"проверка"_q },
				[=](MessageIdsList ids) {
					Check(bool(*generation) && ids.size() == 50000 && ids.front().msg == MsgId(51000), "50000 hits newest first");
					fprintf(stderr, "PASS search 50000 worker %lld ms\n", (long long)elapsed->elapsed());
				});
			controller->searchMessages(u"Проверка"_q, history);
			QTimer::singleShot(1200, [=] {
				for (auto child : widget->findChildren<QWidget*>()) {
					if (auto search = dynamic_cast<Dialogs::InnerWidget*>(child); search && search->isVisible()) {
						const auto count = search->accessibilityChildCount();
						Check(count >= 48 && count < 500, "bounded rows for 50000 matches");
					}
				}
				shot(u"large-search"_q);
				controller->searchMessages({}, {});
				QTimer::singleShot(250, [=] {
					OpenArchive(controller, history->peer->id.value);
					const auto ready = new QTimer(widget);
					QObject::connect(ready, &QTimer::timeout, widget, [=] {
						for (auto list : widget->findChildren<QListWidget*>()) {
							if (!list->isVisible() || list->count() < 35) continue;
							ready->stop();
							ready->deleteLater();
							const auto run = [=] {
								for (auto input : widget->findChildren<QLineEdit*>()) {
									if (!input->isVisible() || input->placeholderText() != Text("search")) continue;
									auto elapsed = QElapsedTimer();
									elapsed.start();
									for (auto c : QStringLiteral("Проверка большой базы 50000")) input->insert(QString(c));
									fprintf(stderr, "PASS archive 50000 typing %lld ms\n", (long long)elapsed.elapsed());
									Check(elapsed.elapsed() < 250, "typing remains responsive");
									QTimer::singleShot(700, [=] {
										Check(ranges::any_of(widget->findChildren<QListWidget*>(), [](auto list) {
											return list->isVisible() && list->count() == 2
												&& !list->item(0)->data(Qt::UserRole).isValid()
												&& list->item(1)->text() == u"Проверка большой базы 50000";
										}), "latest query wins on 50000 rows");
										shot(u"large-archive"_q);
										std::_Exit(0);
									});
									return;
								}
								Check(false, "large archive input");
							};
							run();
							return;
						}
					});
					ready->start(100);
					QTimer::singleShot(15000, [=] { Check(false, "archive load deadline"); });
				});
			});
		});
	});
}

} // namespace Memo::Fixture
