#pragma once
#include "memo/rules.h"
#include "memo/visible_animation.h"
#include "ui/widgets/fields/input_field.h"
#include "memo/setting_link.h"
#include "memo/options.h"

namespace Memo::Fixture {
void TestPanel(Window::SessionController *c, int index);
void TestPicture(Window::SessionController *c);
bool TestVault();
bool TestNotes(Window::SessionController *c);

inline void Step3(Window::SessionController *controller, QString root) {
	const auto widget = Core::App().activePrimaryWindow()->widget();
	widget->resize(520, 800);
	{
		auto animation = Ui::Animations::Basic([] {});
		auto window = QWidget();
		window.setAttribute(Qt::WA_DontShowOnScreen);
		auto child = QWidget(&window);
		AnimateWhileShown(&child, animation);
		Check(!animation.animating(), "hidden animation suspended");
		window.show();
		Check(animation.animating(), "visible animation started");
		window.hide();
		Check(!animation.animating(), "animation stopped on hide");
		window.show();
		Check(animation.animating(), "animation resumed on show");
	}
	Check(ImportSettings(R"({"save_deleted":false,"show_seconds":true})"), "legacy preferences");
	Check(!Preferences().saveDeleted && Preferences().seconds && Enabled("voice_resume")
		&& Enabled("voice_autoplay") && !Enabled("round_light"), "new defaults and old values");
	Check(!Enabled("filter_show") && !Enabled("keep_deleted_notification")
		&& !Enabled("beacon_muted") && Option("beacon_words").toString().isEmpty()
		&& !Option("unanswered_hours").toInt(), "step four opt-in defaults");
	auto data = QJsonDocument::fromJson(ExportSettings()).object();
	data.insert(u"unanswered_hours"_q, 24);
	data.insert(u"filter_show"_q, true);
	data.insert(u"beacon_words"_q, u"ёж, review"_q);
	data.insert(u"beacon_muted"_q, true);
	data.insert(u"keep_deleted_notification"_q, true);
	Check(Option("deleted_opacity").toInt() == 62 && !Enabled("compact_chats")
		&& !Enabled("night_schedule") && Option("avatar_radius").toInt() == 50, "appearance defaults");
	Check(!ImportSettings(R"({"deleted_opacity":29})") && !ImportSettings(R"({"deleted_mark":"12345678901234567"})"), "opacity and label validation");
	data.insert(u"deleted_opacity"_q, 75);
	data.insert(u"bubble_radius"_q, 12);
	data.insert(u"deleted_mark"_q, u"✕"_q);
	auto menu = data.value(u"message_menu"_q).toArray();
	Check(menu.size() == 9 && menu[0].toString() == u"msg_repeat" && menu[1].toString() == u"msg_more"
		&& menu[2].toString() == u"details", "default menu");
	Check(ImportSettings(R"({"message_menu":["details","msg_repeat","msg_note","msg_remind","msg_more","msg_author","create","ban","msg_mine"]})")
		&& Option("message_menu").toArray() == menu, "migrate previous default only");
	menu.prepend(menu.takeAt(3));
	menu[0] = u"-msg_note"_q;
	data.insert(u"message_menu"_q, menu);
	Check(ImportSettings(QJsonDocument(data).toJson()) && Option("message_menu").toArray() == menu, "menu order and hidden actions");
	const auto old = ExportSettings();
	Check(ImportSettings(old) && Option("deleted_opacity").toInt() == 75 && Option("deleted_mark").toString() == u"✕" && Enabled("filter_show") && Enabled("beacon_muted")
		&& Enabled("keep_deleted_notification") && Option("unanswered_hours").toInt() == 24
		&& Option("beacon_words").toString() == u"ёж, review", "step four settings round trip");
	Check(!ImportSettings(R"({"unanswered_hours":-1})") && ExportSettings() == old, "reject invalid reply threshold");
	Check(!ImportSettings(R"({"message_menu":["details","details"]})") && ExportSettings() == old, "invalid menu ignored");
	const auto open = [=](QString key) {
		return OpenSetting(controller, QUrl(u"normagram://settings/"_q + key));
	};
	Check(!open(u"fake"_q) && !open(u"save_deleted?value=true"_q), "reject invalid settings links");
	const auto close = [=] { widget->ui_hideSettingsAndLayer(anim::type::instant); };
	const auto shot = [=](QString name) {
		const auto suffix = Window::Theme::IsNightMode() ? u"-dark.png"_q : u"-light.png"_q;
		Check(Test::GrabWidget(widget).save(root + u"/step3-"_q + name + suffix), "capture");
		close();
	};
	const auto archive = [=] {
		const auto now = QDateTime::currentSecsSinceEpoch();
		const auto history = controller->session().data().history(peerFromChat(ChatId(41501)));
		for (auto id = 1; id <= 4; ++id) {
			const auto data = QJsonObject{
				{ u"name"_q, u"Robin"_q }, { u"author"_q, u"41002"_q },
				{ u"chatName"_q, u"Field notes"_q }, { u"deletedAt"_q, now - id * 90 },
				{ u"voice"_q, id == 2 }, { u"duration"_q, 23 },
				{ u"text"_q, id == 1 ? u"See you at 17:30"_q : u"Field notes"_q },
			};
			Check(Database().deleted({ Identity(history, MsgId(id)), now - 900,
				QJsonDocument(data).toJson().toStdString() }), "archive row");
		}
		Database().flush();
		const auto key = Identity(history, MsgId(1));
		const auto token = std::make_shared<int>();
		const auto lookup = [&](Id peer, Id account) {
			return Find(Directory() + u"memo.db"_q,
				{ .account = account, .peer = peer, .text = u"FIELD NOTES"_q }, token);
		};
		Check(lookup(0, key.account).size() == 3 && lookup(key.peer, key.account).size() == 3
			&& lookup(0, key.account + 1).empty(), "deleted search by chat, global and account");
		const auto sql = u"INSERT INTO local_chats(account,peer,locked) VALUES(%1,%2,1)"_q.arg(key.account).arg(key.peer);
		Check(sqlite3_exec(Database().connection(), sql.toUtf8().constData(), nullptr, nullptr, nullptr) == SQLITE_OK
			&& lookup(0, key.account).empty(), "locked chat omitted from global search");
		Check(sqlite3_exec(Database().connection(), (u"DELETE FROM local_chats WHERE account=%1 AND peer=%2"_q.arg(key.account).arg(key.peer)).toUtf8().constData(), nullptr, nullptr, nullptr) == SQLITE_OK
			&& lookup(0, key.account).size() == 3, "unlock restores search");
		Check(TestVault(), "encrypted transfer, wrong password, reopen and deduplication");
		OpenArchive(controller);
	};
	const auto home = [=] { controller->showSettings(PanelId(), anim::type::instant); };
	home();
	QTimer::singleShot(800, [=] { shot(u"welcome"_q); home(); });
	for (auto i = 0; i != 2; ++i) {
		const auto at = 1500 + 4000 * i;
		QTimer::singleShot(at, [=] { shot(u"home"_q); Check(open(u"show_seconds"_q), "open appearance"); });
		QTimer::singleShot(at + 750, [=] { shot(u"look"_q); Check(open(u"voice_resume"_q), "open playback"); });
		QTimer::singleShot(at + 1500, [=] { shot(u"media"_q); Check(open(u"message_menu"_q), "open menu"); });
		QTimer::singleShot(at + 2250, [=] {
			shot(u"chats"_q);
			Check(ExportSettings() == old, "navigation preserves preferences");
			if (i) {
				TestPanel(controller, 0);
				QTimer::singleShot(550, [=] { shot(u"order"_q); TestPanel(controller, 1); });
				QTimer::singleShot(1100, [=] { shot(u"preset"_q); Check(TestNotes(controller), "note isolation scheduling and deletion"); });
				QTimer::singleShot(1650, [=] { shot(u"remind"_q); Check(ExportSettings() == old, "preview without changes"); archive(); });
				QTimer::singleShot(2750, [=] {
					auto list = static_cast<QListWidget*>(nullptr);
					for (const auto child : widget->findChildren<QListWidget*>()) if (child->isVisible()) list = child;
					Check(list && list->count() >= 5, "native archive metrics");
					list->selectAll();
					Check(list->selectedItems().size() == 4, "archive multi selection");
					shot(u"archive"_q);
					home();
					QTimer::singleShot(600, [=] {
						const auto field = dynamic_cast<Ui::InputField*>(widget->findChild<QWidget*>(u"normagram-search"_q));
						Check(field != nullptr, "search field");
						const auto find = [=](QString term, QString key) {
							field->setText(term);
							Check(widget->findChild<QWidget*>(u"hit-"_q + key) != nullptr, "synonym");
						};
						field->setText(QString(4096, 'x'));
						field->setText({});
						find(u"корзина"_q, u"save_deleted"_q);
						find(u"невидимка"_q, u"enabled"_q);
						find(u"инкогнито"_q, u"story_view_mode"_q);
						find(u"УДАЛЕННЫЕ"_q, u"save_deleted"_q);
						find(u"кружки"_q, u"voice_autoplay"_q);
						find(u"кружки"_q, u"round_light"_q);
						find(u"кружки"_q, u"voice_resume"_q);
						QTimer::singleShot(350, [=] {
							shot(u"search"_q);
							for (auto j = 0; j != 2; ++j) {
								const auto start = 200 + 8800 * j;
								QTimer::singleShot(start, [=] { Check(open(u"beacon_words"_q), "open notifications"); });
								QTimer::singleShot(start + 800, [=] { shot(u"alerts"_q); Check(open(u"filter_show"_q), "open filters"); });
								QTimer::singleShot(start + 1600, [=] { shot(u"filters"_q); EditRule({}, u"Field notes"_q); });
								QTimer::singleShot(start + 2400, [=] {
									shot(u"phrase"_q);
									Check(ExportSettings() == old, "editing preview is read only");
									TestPanel(controller, 2);
								});
								QTimer::singleShot(start + 3150, [=] { shot(u"label"_q); TestPanel(controller, 3); });
								QTimer::singleShot(start + 3900, [=] { shot(u"weekly"_q); TestPanel(controller, 4); });
								QTimer::singleShot(start + 4700, [=] { shot(u"integrity"_q); TestPanel(controller, 5); });
								QTimer::singleShot(start + 5450, [=] { shot(u"switcher"_q); TestPicture(controller); });
								QTimer::singleShot(start + 6200, [=] { shot(u"picture"_q); Check(open(u"backup_save"_q), "open tools"); });
								QTimer::singleShot(start + 7100, [=] { shot(u"tools"_q); Check(open(u"bubble_width"_q), "open geometry"); });
								QTimer::singleShot(start + 7900, [=] {
									shot(u"geometry"_q);
									if (j) std::_Exit(0);
									Window::Theme::ToggleNightMode();
									Window::Theme::KeepApplied();
								});
							}
						});
					});
				});
				return;
			}
			Core::App().settings().setSystemDarkModeEnabled(false);
			Window::Theme::ToggleNightMode();
			Window::Theme::KeepApplied();
			QTimer::singleShot(900, home);
		});
	}
}
} // namespace Memo::Fixture
