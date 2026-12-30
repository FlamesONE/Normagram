#include "QtWidgets/QColorDialog"
#include "ui/widgets/continuous_sliders.h"
#include "window/themes/window_theme.h"
#include "memo/desktop.h"
#include "memo/icons.h"
#include "QtCore/QUuid"
#include "data/data_user.h"
#include "lang/lang_instance.h"
#include "memo/notes.h"
#include "memo/copies.h"
#include "QtWidgets/QKeySequenceEdit"
#include "QtGui/QShortcut"
#include "memo/ghost_controls.h"
#include "memo/once.h"
#include "memo/browser.h"
#include "data/stickers/data_stickers.h"
#include "memo/panel.h"

#include "memo/ghost.h"
#include "memo/media.h"
#include "memo/strings.h"
#include "memo/timeline.h"
#include "memo/rules.h"
#include "data/data_session.h"
#include "data/data_peer.h"
#include "history/history.h"
#include "lang/lang_keys.h"
#include "main/main_domain.h"
#include "main/main_account.h"
#include "main/main_session.h"
#include "settings/settings_builder.h"
#include "settings/settings_common_session.h"
#include "settings/sections/settings_main.h"
#include "ui/boxes/confirm_box.h"
#include "ui/layers/generic_box.h"
#include "ui/ui_utility.h"
#include "ui/widgets/buttons.h"
#include "ui/widgets/fields/input_field.h"
#include "ui/widgets/labels.h"
#include "ui/widgets/menu/menu_add_action_callback.h"
#include "ui/wrap/vertical_layout.h"
#include "window/window_session_controller.h"
#include "styles/style_boxes.h"
#include "styles/style_layers.h"
#include "styles/style_menu_icons.h"
#include "styles/style_settings.h"

#include <QtCore/QJsonObject>
#include <QtCore/QLocale>
#include <QtCore/QUrl>
#include <QtCore/QSaveFile>
#include <QtCore/QTimer>
#include <QtGui/QDesktopServices>
#include <QtWidgets/QFileDialog>

#include "memo/panel_tools.h"
#include "memo/chat_tools.h"
#include "memo/backup_ui.h"
#include "memo/desktop_impl.h"

namespace Memo {
namespace {

using namespace ::Settings::Builder;
using Controller = Window::SessionController;
using BoxPtr = not_null<Ui::GenericBox*>;
enum class Page { Home, Archive, Privacy, Filters, Chats, Media, Look, Tools };

const char *Name(Page page) {
	switch (page) {
	case Page::Home: return "home";
	case Page::Archive: return "history";
	case Page::Privacy: return "ghost";
	case Page::Filters: return "filters";
	case Page::Chats: return "chats";
	case Page::Media: return "ng_media";
	case Page::Look: return "ng_look";
	case Page::Tools: return "ng_tools";
	}
	Unexpected("Normagram page");
}

void Update(Controller *controller, const Settings &settings) {
	const auto title = AppTitle();
	if (!SaveSettings(settings)) {
		controller->showToast(Text("failed"));
	}
	if (title != AppTitle()) ApplyLook();
}

void Cancel(BoxPtr box) {
	box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
}

auto Row(not_null<Ui::VerticalLayout*> list, QString title, Fn<void()> click) {
	const auto button = ::Settings::AddButtonWithIcon(
		list, rpl::single(std::move(title)), st::settingsButtonNoIcon);
	button->addClickHandler(std::move(click));
	return button;
}

void Deleted(Controller *controller, Id peer) {
	OpenArchive(controller, peer);
}

void ImportPreview(Controller *c, QByteArray bytes) {
	const auto object = QJsonDocument::fromJson(bytes).object();
	const auto rules = object.value(u"filters"_q).toArray();
	const auto existing = Json(Preferences()).value(u"filters"_q).toArray();
	auto seen = std::set<qint64>();
	auto added = 0;
	auto same = 0;
	auto bad = 0;
	for (const auto entry : rules) {
		const auto data = entry.toObject();
		const auto id = data.value(u"id"_q).toInteger();
		auto filter = Filter();
		filter.expression = QRegularExpression(data.value(u"pattern"_q).toString());
		if (!id || !seen.insert(id).second || !PrepareRule(filter)
			|| !data.value(u"enabled"_q).isBool() || !data.value(u"ignore_case"_q).isBool()
			|| !data.value(u"reversed"_q).isBool() || data.value(u"peer"_q).toInteger(INT64_MIN) == INT64_MIN) ++bad;
		else if (existing.contains(entry)) ++same;
		else ++added;
	}
	const auto summary = Text("filter_import").arg(added).arg(same).arg(bad);
	if (bad || object.isEmpty()) {
		c->show(Ui::MakeInformBox(bad ? summary : Text("invalid")));
		return;
	}
	c->show(Ui::MakeConfirmBox({
		.text = summary + '\n' + Text("import"),
		.confirmed = crl::guard(c, [=] { c->showToast(Text(ImportSettings(bytes) ? "done" : "invalid")); }),
		.confirmText = Text("import"),
	}));
}

void Transfer(Controller *controller, bool exporting) {
	const auto weak = base::make_weak(controller);
	const auto path = exporting
		? QFileDialog::getSaveFileName(nullptr, Text("export"), u"Normagram.json"_q, u"JSON (*.json)"_q)
		: QFileDialog::getOpenFileName(nullptr, Text("import"), {}, u"JSON (*.json)"_q);
	if (!weak || path.isEmpty()) {
		return;
	}
	if (exporting) {
		auto file = QSaveFile(path);
		const auto json = ExportSettings();
		const auto ok = file.open(QIODevice::WriteOnly)
			&& file.write(json) == json.size() && file.commit();
		controller->showToast(Text(ok ? "done" : "failed"));
	} else {
		auto file = QFile(path);
		if (!file.open(QIODevice::ReadOnly) || file.size() >= 8 * 1024 * 1024) controller->showToast(Text("invalid"));
		else ImportPreview(controller, file.readAll());
	}
}

void Limit(Controller *controller) {
	controller->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("limit"));
		const auto input = box->addRow(object_ptr<Ui::InputField>(
			box, st::settingsDeviceName, Phrase("limit"), QString::number(Preferences().mediaLimitMB)));
		box->addRow(object_ptr<Ui::FlatLabel>(box, Phrase("limit_hint"), st::boxLabel));
		box->addButton(Phrase("save"), [=] {
			auto valid = false;
			const auto mb = input->getLastText().toInt(&valid);
			if (!valid || mb < 0) {
				input->showError();
				return;
			}
			auto settings = Preferences();
			settings.mediaLimitMB = mb;
			Update(controller, settings);
			box->closeBox();
		});
		Cancel(box);
	}));
}

void Usage(Controller *controller, bool clear) {
	const auto account = Id(controller->session().uniqueId());
	const auto messages = Database().archiveBytes(account);
	AccountMedia(account, false, crl::guard(controller, [=](qint64 media) {
		if (messages < 0 || media < 0) {
			controller->showToast(Text("failed"));
			return;
		}
		if (!clear) {
			controller->show(Ui::MakeInformBox(Text("space").arg(
				Catalog::ArchiveSize(messages), Catalog::ArchiveSize(media))));
			return;
		}
		controller->show(Ui::MakeConfirmBox({
			.text = Text("clear_text").arg(Catalog::ArchiveSize(messages + media)),
			.confirmed = crl::guard(controller, [=] {
				const auto local = Once::Records();
				if (!Database().clearArchive(account) || (local && !local->clearArchive(account))) {
					controller->showToast(Text("failed"));
					return;
				}
				ClearVisible(account);
				AccountMedia(account, true, crl::guard(controller, [=](qint64 bytes) {
					controller->showToast(Text(bytes < 0 ? "failed" : "done"));
				}));
			}),
			.confirmText = Text("clear"),
		}));
	}));
}

template <typename Get>
auto Value(Get get) {
	return rpl::single() | rpl::then(Changes()) | rpl::map([=] { return get(Preferences()); });
}

void Action(SectionBuilder &builder, const char *key, Fn<void()> click,
		rpl::producer<QString> label = {}) {
	const auto button = builder.addButton({
		.id = u"normagram/"_q + QString::fromLatin1(key),
		.title = Phrase(key),
		.icon = { RowIcon(key) },
		.label = std::move(label),
		.onClick = std::move(click),
	});
	if (std::string_view(key) == "g_shortcut") ResetOne(button, builder.controller(), u"ghost_shortcut"_q);
}

void Boolean(SectionBuilder &b, const char *key) {
	const auto c = b.controller();
	const auto button = b.addButton({
		.id = u"normagram/"_q + QString::fromLatin1(key),
		.title = Phrase(key),
		.icon = { RowIcon(key) },
		.toggled = Value([=](const Settings &) { return Enabled(key); }),
	});
	ResetOne(button, c, QString::fromLatin1(key));
	if (button) {
		button->toggledChanges() | rpl::on_next([=](bool value) {
			if (Enabled(key) != value) {
				auto s = Preferences();
				s.options.insert(QLatin1String(key), value);
				Update(c, s);
			}
		}, button->lifetime());
	}
}

void Choice(SectionBuilder &b, const char *key, std::vector<QJsonValue> values) {
	const auto c = b.controller();
	const auto label = [=](const QJsonValue &v) {
		if (std::string_view(key).starts_with("night_")) return QTime(v.toInt(), 0).toString(u"HH:mm"_q);
		if (std::string_view(key) == "unanswered_hours") return v.toInt()
			? Text("chat_hours").arg(v.toInt()) : Text("ng_off");
		return v.isString() ? Text(v.toString().toLatin1().constData())
			: v.toInt() ? QString::number(v.toInt()) : Text("unlimited");
	};
	ResetOne(b.addButton({
		.id = u"normagram/"_q + QString::fromLatin1(key),
		.title = Phrase(key),
		.icon = { RowIcon(key) },
		.label = Value([=](const Settings &) { return label(Option(key)); }),
		.onClick = [=] {
			c->show(Box([=](BoxPtr box) {
				box->setTitle(Phrase(key));
				const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
				for (const auto &v : values) {
					Row(list, label(v), [=] {
						auto s = Preferences();
						s.options.insert(QLatin1String(key), v);
						Update(c, s);
						if (std::string_view(key) == "recent_stickers_limit") {
							c->session().data().stickers().notifyRecentUpdated(Data::StickersType::Stickers);
						}
						box->closeBox();
					});
				}
				Cancel(box);
			}));
		},
	}), c, QString::fromLatin1(key));
}

void Switches(SectionBuilder &builder, const auto &fields, int mode = 0) {
	const auto controller = builder.controller();
	for (const auto &[key, field] : fields) {
		const auto name = std::string_view(key);
		const auto appearance = name.starts_with("hide_") || name == "show_seconds";
		if ((mode == 1 && appearance) || (mode == 2 && !appearance)) continue;
		if (name == "show_label") {
			Boolean(builder, "save_view_once");
			builder.addDividerText(Phrase("privacy_files"));
		}
		if (name == "show_label" || name == "confirm_sticker" || name == "hide_ads") {
			builder.addSubsectionTitle(Phrase(name == "show_label" ? "appearance_group"
				: name == "hide_ads" ? "visibility_group" : "sending_group"));
		}
		const auto button = builder.addButton({
			.id = u"normagram/"_q + QString::fromLatin1(key),
			.title = Phrase(key),
			.icon = { RowIcon(key) },
			.toggled = Value([=](const Settings &s) { return s.*field; }),
		});
		ResetOne(button, controller, QString::fromLatin1(key));
		if (button) {
			Value([=](const Settings &s) {
				return name == "filters_in_chats" ? !s.filtersEnabled
					: name == "save_bots" || name == "save_media" ? (!s.saveDeleted && !s.saveEdits)
					: name == "save_expired"
						|| name == "show_label" || name == "translucent" ? !s.saveDeleted
					: false;
			}) | rpl::on_next([=](bool disabled) {
				button->setDisabled(disabled);
				button->setColorOverride(disabled
					? std::optional(st::windowSubTextFg->c) : std::nullopt);
			}, button->lifetime());
			button->toggledValue() | rpl::on_next([=](bool value) {
				if (Preferences().*field != value) {
					auto s = Preferences();
					s.*field = value;
					Update(controller, s);
				}
			}, button->lifetime());
		}
	}
}

const char *SilentTitle(SilentMode mode) {
	return mode == SilentMode::Ghost ? "when_ghost" : SilentKey(mode);
}

void Privacy(SectionBuilder &builder) {
	const auto controller = builder.controller();
	const auto session = builder.session();
	Switches(builder, std::array{ std::pair{ "account", &Settings::perAccount } });
	builder.addSubsectionTitle(Phrase("story_group"));
	ResetOne(builder.addButton({
		.id = u"normagram/story_view_mode"_q,
		.title = Phrase("story_view_mode"),
		.icon = { RowIcon("story_view_mode") },
		.label = Value([=](const Settings &) { return Text(StoryKey(Mode(session).stories)); }),
		.onClick = [=] {
			controller->show(Box([=](BoxPtr box) {
				box->setTitle(Phrase("story_view_mode"));
				const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
				for (const auto value : { StoryMode::Ask, StoryMode::Incognito, StoryMode::Open }) {
					Row(list, Text(StoryKey(value)), [=] {
						auto s = Preferences();
						auto mode = Mode(session);
						mode.stories = value;
						if (s.perAccount) {
							s.accounts[QString::number(session->userId().bare)] = mode;
						} else {
							s.ghost = mode;
						}
						Update(controller, s);
						box->closeBox();
					});
				}
				Cancel(box);
			}));
		},
	}), controller, u"story_view_mode"_q);
	builder.addSubsectionTitle(Phrase("activity_group"));
	Boolean(builder, "show_ghost_status");
	Action(builder, "g_panel", [=] { GhostPanel(controller); });
	Action(builder, "g_shortcut", [=] {
		controller->show(Box([=](BoxPtr box) {
			box->setTitle(Phrase("g_shortcut"));
			const auto row = box->addRow(object_ptr<Ui::RpWidget>(box));
			const auto edit = new QKeySequenceEdit(QKeySequence::fromString(
				Option("ghost_shortcut").toString(), QKeySequence::PortableText), row);
			edit->setClearButtonEnabled(true);
			row->resize(style::ConvertScale(260), edit->sizeHint().height());
			row->widthValue() | rpl::on_next([=](int width) { edit->resize(width, row->height()); }, row->lifetime());
			box->addButton(Phrase("st_save"), [=] {
				auto s = Preferences();
				s.options.insert(u"ghost_shortcut"_q, edit->keySequence().toString(QKeySequence::PortableText));
				Update(controller, s);
				box->closeBox();
			});
			Cancel(box);
		}));
	});
	for (const auto &[key, field] : GhostFields) {
		if (field == &Ghost::schedule_messages) {
			builder.addSubsectionTitle(Phrase("sending_group"));
		}
		const auto button = builder.addButton({
			.id = u"normagram/"_q + QString::fromLatin1(key),
			.title = Phrase(key),
			.icon = { RowIcon(key) },
			.toggled = Value([=](const Settings &) { return Mode(session).*field; }),
		});
		ResetOne(button, controller, QString::fromLatin1(key));
		if (button) {
			Value([=](const Settings &) {
				const auto mode = Mode(session);
				return field != &Ghost::enabled && (!mode.enabled
					|| (field == &Ghost::read_after_reply && !mode.hide_read)
					|| (field == &Ghost::offline_after_online && !mode.hide_online));
			}) | rpl::on_next([=](bool disabled) {
				button->setDisabled(disabled);
				button->setColorOverride(disabled
					? std::optional(st::windowSubTextFg->c) : std::nullopt);
			}, button->lifetime());
			button->toggledValue() | rpl::on_next([=](bool value) {
				auto mode = Mode(session);
				if (mode.*field == value) {
					return;
				}
				if (field == &Ghost::enabled) {
					Toggle(session);
					return;
				}
				auto s = Preferences();
				mode.*field = value;
				if (s.perAccount) {
					s.accounts[QString::number(session->userId().bare)] = mode;
				} else {
					s.ghost = mode;
				}
				Update(controller, s);
			}, button->lifetime());
		}
		if (field == &Ghost::enabled) {
			builder.addDividerText(Phrase("ghost_hint"));
		}
	}
	ResetOne(builder.addButton({
		.id = u"normagram/silent_mode"_q,
		.title = Phrase("silent_mode"),
		.icon = { RowIcon("silent_mode") },
		.label = Value([=](const Settings &) { return Text(SilentTitle(Mode(session).silent)); }),
		.onClick = [=] {
			controller->show(Box([=](BoxPtr box) {
				box->setTitle(Phrase("silent_mode"));
				const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
				for (const auto value : { SilentMode::Never, SilentMode::Ghost, SilentMode::Always }) {
					Row(list, Text(SilentTitle(value)), [=] {
						auto s = Preferences();
						auto mode = Mode(session);
						mode.silent = value;
						if (s.perAccount) {
							s.accounts[QString::number(session->userId().bare)] = mode;
						} else {
							s.ghost = mode;
						}
						Update(controller, s);
						box->closeBox();
					});
				}
				Cancel(box);
			}));
		},
	}), controller, u"silent_mode"_q);
}

void Reset(Controller *controller, Page page) {
	auto s = Preferences();
	const auto defaults = Settings();
	switch (page) {
	case Page::Archive:
		static_cast<HistorySettings&>(s) = {};
		for (const auto key : { "show_deleted_time", "save_chat_on_delete", "save_view_once", "history_chats", "collapse_deleted", "deleted_in_preview" }) {
			s.options.remove(QLatin1String(key));
		}
		break;
	case Page::Privacy:
		s.ghost = {};
		s.accounts.clear();
		s.perAccount = false;
		s.options.remove(u"exclusions"_q);
		s.options.remove(u"show_ghost_status"_q);
		s.options.remove(u"ghost_shortcut"_q);
		s.options.remove(u"ghost_until"_q);
		break;
	case Page::Filters:
		s.options.remove(u"filter_show"_q);
		for (const auto &[key, field] : FilterFields) s.*field = defaults.*field;
		s.filters.clear();
		s.shadowBan.clear();
		break;
	case Page::Chats:
	case Page::Look:
		for (const auto &[key, field] : ChatFields) {
			const auto name = std::string_view(key);
			if ((page == Page::Look) == (name == "show_seconds" || name.starts_with("hide_"))) s.*field = defaults.*field;
		}
		if (page == Page::Look) {
			s.showPeerId = defaults.showPeerId;
			for (const auto key : { "bubble_width", "bubble_radius", "avatar_radius", "deleted_opacity", "deleted_mark", "compact_chats", "original_look", "night_schedule", "night_start", "night_end", "account_accents" }) s.options.remove(QLatin1String(key));
		}
		else {
			s.options.remove(u"message_menu"_q);
			s.options.remove(u"unanswered_hours"_q);
			s.options.remove(u"beacon_words"_q);
			s.options.remove(u"beacon_muted"_q);
			s.options.remove(u"keep_deleted_notification"_q);
		}
		break;
	case Page::Tools: return;
	case Page::Media:
		for (const auto key : { "voice_autoplay", "voice_resume", "round_light", "frequent_stickers", "recent_stickers_limit", "only_added_stickers", "hide_greeting_sticker" }) {
			s.options.remove(QLatin1String(key));
		}
		break;
	case Page::Home: s = {}; break;
	}
	Confirm(controller, s, page == Page::Home ? "reset_all" : "reset", false);

}

template <Page Which>
class Panel final : public ::Settings::Section<Panel<Which>> {
public:
	Panel(QWidget *parent, not_null<Controller*> controller);
	rpl::producer<QString> title() override { return Phrase(Name(Which)); }
};

#include "memo/appearance.h"

void Build(SectionBuilder &b, Page page) {
	const auto c = b.controller();
	b.addSkip();
	if (page == Page::Home) {
		auto shown = Search(b);
		b.scope([&] {
		const auto session = b.session();
		const auto link = [&](Page part, ::Settings::Type type, const style::icon *icon) {
			const auto button = b.addSectionButton({
				.title = Phrase(Name(part)),
				.targetSection = type,
				.icon = { icon },
			});
			if (!button) {
				return;
			}
			if (part == Page::Privacy) {
				button->toggleOn(Value([=](const Settings &) { return Mode(session).enabled; }), true);
				ResetOne(button, c, u"enabled"_q);
				const auto hit = Ui::CreateChild<Ui::AbstractButton>(button);
				hit->setPointerCursor(true);
				hit->setClickedCallback([=] { Toggle(session); });
				button->sizeValue() | rpl::on_next([=](QSize size) {
					const auto width = style::ConvertScale(68);
					hit->setGeometry(size.width() - width, 0, width, size.height());
				}, hit->lifetime());
			}
			const auto hint = part == Page::Archive ? "archive_hint"
				: part == Page::Privacy ? "privacy_hint"
				: part == Page::Filters ? "filters_hint"
				: part == Page::Look ? "ng_look_hint"
				: part == Page::Media ? "ng_media_hint"
				: part == Page::Tools ? "ng_tools_hint" : "ng_chats_hint";
			const auto label = Ui::CreateChild<Ui::FlatLabel>(
				button, Phrase(hint), st::settingsExperimentalAbout);
			label->setAttribute(Qt::WA_TransparentForMouseEvents);
			if (part == Page::Archive) {
				const auto account = Id(session->uniqueId());
				Copies::Query q(Database().connection(), "SELECT count(*) FROM messages WHERE account=?", { account });
				const auto count = q.next() ? q.number(0) : 0;
				AccountMedia(account, false, crl::guard(label, [=](qint64 bytes) {
					if (bytes < 0 || (!bytes && !count)) return;
					label->setText(Text("ng_count").arg(count).arg(Catalog::ArchiveSize(bytes)));
				}));
			}
			auto padding = button->st().padding;
			padding.setBottom(padding.bottom() + st::settingsExperimentalAbout.style.font->height);
			button->setPaddingOverride(padding);
			button->sizeValue() | rpl::on_next([=](QSize size) {
				label->resizeToWidth(std::max(1, size.width() - padding.left() - padding.right()));
				label->moveToLeft(padding.left(), size.height() - padding.bottom());
			}, label->lifetime());
		};
		link(Page::Archive, Panel<Page::Archive>::Id(), &st::menuIconTimer);
		link(Page::Privacy, Panel<Page::Privacy>::Id(), &st::menuIconNormaGhost);
		link(Page::Filters, Panel<Page::Filters>::Id(), &st::menuIconManage);
		link(Page::Chats, Panel<Page::Chats>::Id(), &st::menuIconChatBubble);
		link(Page::Media, Panel<Page::Media>::Id(), &st::menuIconStickers);
		link(Page::Look, Panel<Page::Look>::Id(), &st::menuIconPhoto);
		link(Page::Tools, Panel<Page::Tools>::Id(), &st::menuIconSettings);
		if (b.container()) {
			const auto marker = Directory() + u"welcome-v1"_q;
			if (!QFileInfo::exists(marker)) QTimer::singleShot(240, b.container(), [=] {
				auto file = QFile(marker);
				if (file.open(QIODevice::WriteOnly | QIODevice::NewOnly)) Onboard(c);
			});
		}
		b.addDivider();
		Action(b, "reset_all", [=] { Reset(c, page); });
		}, std::move(shown));
		return;
	} else if (page == Page::Tools) {
		Action(b, "msg_notes", [=] { Notes(c); });
		Action(b, "jump_box", [=] { JumpBox(c); });
		Action(b, "stream_mode", [] { ToggleStream(); });
		b.addDividerText(Phrase("stream_info"));
		Boolean(b, "tray_ghost");
		Boolean(b, "tray_stream");
		Boolean(b, "tray_recent");
		const auto safe = [=](Fn<void()> done) {
			if (Vault::Busy) return;
			Copies::Query q(Database().connection(), "SELECT count(*) FROM local_chats WHERE locked=1 AND ?1=0", {});
			if (!q.next() || q.number(0)) Authenticate(c, std::move(done));
			else done();
		};
		Action(b, "backup_save", [=] { safe([=] { Vault::Transfer(c, true); }); });
		Action(b, "backup_load", [=] { safe([=] { Vault::Transfer(c, false); }); });
		Action(b, "weekly", [=] { safe([=] { Vault::Schedule(c); }); });
		Action(b, "backup_check", [=] { Vault::Check(c); });
		Action(b, "ng_changed", [=] {
			const auto list = Differences(Json(Settings()), Json(Preferences()));
			if (list.empty()) c->showToast(Text("ng_same"));
			else Preview(c, list, "ng_changed");
		});
		Action(b, "ng_presets", [=] {
			c->show(Box([=](BoxPtr box) {
				box->setTitle(Phrase("ng_presets"));
				const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
				auto i = 0;
				for (const auto name : { "ng_normal", "ng_private", "ng_all" }) {
					Row(list, Text(name), [=] { Confirm(c, Preset(i), "ng_apply", true); });
					++i;
				}
				Cancel(box);
			}));
		});
		Action(b, "ng_intro", [=] { Onboard(c); });
		Action(b, "export", [=] { Transfer(c, true); });
		Action(b, "import", [=] { Transfer(c, false); });
	} else if (page == Page::Archive) {
		b.addSubsectionTitle(Phrase("capture_group"));
		Action(b, "deleted", [=] { Deleted(c, 0); });
		Action(b, "cc_title", [=] { Copies::Library(c); });
		Choice(b, "save_chat_on_delete", { u"ask"_q, u"always"_q });
		Switches(b, Fields);
		Boolean(b, "show_deleted_time");
		Boolean(b, "collapse_deleted");
		Boolean(b, "deleted_in_preview");
		b.addSubsectionTitle(Phrase("files_group"));
		const auto limit = b.addButton({
			.id = u"normagram/limit"_q,
			.title = Phrase("limit"),
			.icon = { RowIcon("limit") },
			.label = Value([](const Settings &s) { return QString::number(s.mediaLimitMB); }),
			.onClick = [=] { Limit(c); },
		});
		ResetOne(limit, c, u"media_limit_mb"_q);
		if (limit) {
			Value([](const Settings &s) { return (!s.saveDeleted && !s.saveEdits) || !s.saveMedia; }
			) | rpl::on_next([=](bool disabled) {
				limit->setDisabled(disabled);
				limit->setColorOverride(disabled
					? std::optional(st::windowSubTextFg->c) : std::nullopt);
			}, limit->lifetime());
		}
		b.addDividerText(Phrase("limit_hint"));
		Action(b, "usage", [=] { Usage(c, false); });
		Action(b, "folder", [] { QDesktopServices::openUrl(QUrl::fromLocalFile(Directory())); });
		Action(b, "clear", [=] { Usage(c, true); });
	} else if (page == Page::Privacy) {
		Privacy(b);
	} else if (page == Page::Filters) {
		b.addSubsectionTitle(Phrase("rules_group"));
		Switches(b, FilterFields);
		Boolean(b, "filter_show");
		Action(b, "create", [=] { EditRule({}, {}); });
		Action(b, "manage", [=] { ManageRules(c); });
		Action(b, "banned", [=] { ManageBans(c); });
	} else if (page == Page::Chats) {
		ResetOne(b.addButton({
			.id = u"normagram/message_menu"_q,
			.title = Phrase("message_menu"),
			.icon = { RowIcon("message_menu") },
			.onClick = [=] { MenuOrder(c); },
		}), c, u"message_menu"_q);
		Choice(b, "unanswered_hours", { 0, 1, 6, 12, 24, 48, 72, 168 });
		Action(b, "chat_drafts", [=] { Drafts(c); });
		Switches(b, ChatFields, 1);
		b.addSubsectionTitle(Phrase("a_group"));
		Boolean(b, "keep_deleted_notification");
		ResetOne(b.addButton({
			.id = u"normagram/beacon_words"_q,
			.title = Phrase("beacon_words"),
			.icon = { RowIcon("beacon_words") },
			.onClick = [=] {
				c->show(Box([=](BoxPtr box) {
					box->setTitle(Phrase("beacon_words"));
					const auto input = box->addRow(object_ptr<Ui::InputField>(box,
						st::settingsDeviceName, Ui::InputField::Mode::MultiLine, Phrase("a_hint"),
						Option("beacon_words").toString()));
					input->setMaxLength(1024);
					box->setFocusCallback([=] { input->setFocusFast(); });
					box->addButton(Phrase("save"), [=] {
						auto s = Preferences();
						s.options.insert(u"beacon_words"_q, input->getLastText().trimmed());
						Update(c, s);
						box->closeBox();
					});
					Cancel(box);
				}));
			},
		}), c, u"beacon_words"_q);
		Boolean(b, "beacon_muted");
		b.addDividerText(Phrase("a_choose"));
	} else if (page == Page::Media) {
		Boolean(b, "voice_autoplay");
		Boolean(b, "voice_resume");
		Boolean(b, "round_light");
		b.addSubsectionTitle(Phrase("sticker_group"));
		Choice(b, "recent_stickers_limit", { 30, 100, 200, 0 });
		Boolean(b, "frequent_stickers");
		Boolean(b, "only_added_stickers");
		Boolean(b, "hide_greeting_sticker");
	} else {
		Boolean(b, "original_look");
		b.addDividerText(Phrase("original_info"));
		Example(b);
		ScaleSetting(b, "bubble_width", 320, 720, 430);
		ScaleSetting(b, "bubble_radius", 1, 18, 16);
		ScaleSetting(b, "avatar_radius", 1, 50, 50);
		ScaleSetting(b, "deleted_opacity", 30, 100, 62);
		Action(b, "deleted_mark", [=] { MarkBox(c); }, Value([](const Settings &s) {
			const auto mark = Option("deleted_mark").toString();
			return !s.showDeletedLabel ? Text("ng_off") : mark.isEmpty() ? Text("mark_bin") : mark;
		}));
		Boolean(b, "compact_chats");
		b.addDividerText(Phrase("look_hint"));
		Boolean(b, "night_schedule");
		auto hours = std::vector<QJsonValue>();
		for (auto i = 0; i < 24; ++i) hours.emplace_back(i);
		Choice(b, "night_start", hours);
		Choice(b, "night_end", hours);
		Action(b, "account_accents", [=] {
			auto s = Preferences();
			auto accents = Option("account_accents").toObject();
			const auto key = QString::number(c->session().userId().bare);
			const auto color = QColorDialog::getColor(QColor(accents.value(key).toString()), c->widget(), Text("account_accents"));
			if (!color.isValid()) return;
			accents.insert(key, color.name());
			s.options.insert(u"account_accents"_q, accents);
			Update(c, s);
			c->widget()->update();
		}, Value([=](const Settings &) {
			const auto id = QString::number(c->session().userId().bare);
			return Option("account_accents").toObject().value(id).toString(Text("default"));
		}));
		b.addSubsectionTitle(Phrase("appearance_group"));
		ResetOne(b.addButton({
			.id = u"normagram/format"_q,
			.title = Phrase("format"),
			.icon = { RowIcon("format") },
			.label = Value([](const Settings &s) { return Text(s.showPeerId.toLatin1().constData()); }),
			.onClick = [=] {
				auto s = Preferences();
				s.showPeerId = (s.showPeerId == u"off"_q) ? u"telegram"_q
					: (s.showPeerId == u"telegram"_q) ? u"bot_api"_q : u"off"_q;
				Update(c, s);
			},
		}), c, u"show_peer_id"_q);
		Switches(b, ChatFields, 2);
	}
	if (page == Page::Tools) return;
	b.addDivider();
	b.addButton({
		.id = u"normagram/reset/"_q + QString::fromLatin1(Name(page)),
		.title = Phrase(page == Page::Home ? "reset_all" : "reset"),
		.icon = { RowIcon("reset") },
		.onClick = [=] { Reset(c, page); },
	});
	b.addSkip();
}

template <Page Which>
BuildHelper Register() {
	return BuildHelper({
		.id = Panel<Which>::Id(),
		.parentId = (Which == Page::Home) ? ::Settings::MainId() : Panel<Page::Home>::Id(),
		.title = &tr::lng_settings_section_chat_settings,
		.icon = Which == Page::Home ? &st::menuIconNormagram
			: Which == Page::Privacy ? &st::menuIconNormaGhost
			: Which == Page::Filters ? &st::menuIconManage
			: Which == Page::Media ? &st::menuIconStickers
			: Which == Page::Look ? &st::menuIconPhoto
			: Which == Page::Tools ? &st::menuIconSettings
			: Which == Page::Chats ? &st::menuIconChatBubble : &st::menuIconTimer,
		.localizedTitle = [] { return Text(Name(Which)); },
	}, [](SectionBuilder &builder) { Build(builder, Which); });
}

const auto Home = Register<Page::Home>();
const auto Archive = Register<Page::Archive>();
const auto GhostPage = Register<Page::Privacy>();
const auto Filters = Register<Page::Filters>();
const auto Chats = Register<Page::Chats>();
const auto MediaPage = Register<Page::Media>();
const auto Look = Register<Page::Look>();
const auto ToolsPage = Register<Page::Tools>();

template <Page Which>
Panel<Which>::Panel(QWidget *parent, not_null<Controller*> controller)
: ::Settings::Section<Panel<Which>>(parent, controller) {
	const auto content = Ui::CreateChild<Ui::VerticalLayout>(this);
	const auto &helper = (Which == Page::Home) ? Home
		: (Which == Page::Archive) ? Archive
		: (Which == Page::Privacy) ? GhostPage
		: (Which == Page::Filters) ? Filters
		: (Which == Page::Look) ? Look
		: (Which == Page::Media) ? MediaPage
		: (Which == Page::Tools) ? ToolsPage : Chats;
	this->build(content, helper.build);
	Ui::ResizeFitChild(this, content);
}

} // namespace

bool OpenSetting(Controller *controller, const QUrl &url) {
	if (url.scheme() != u"normagram" || url.authority() != u"settings"
		|| url.hasQuery() || url.hasFragment() || !url.path().startsWith('/')) return false;
	return Jump(controller, url.path().mid(1));
}

void BindGhost(Ui::RpWidget *parent, Controller *controller) {
	const auto theme = new QTimer(parent);
	QObject::connect(theme, &QTimer::timeout, parent, [] { ApplyNight(); });
	theme->start(60000);
	QTimer::singleShot(500, parent, [] { ApplyNight(); });
	const auto weekly = new QTimer(parent);
	QObject::connect(weekly, &QTimer::timeout, parent, [=] { Vault::Tick(controller); });
	weekly->start(3600000);
	QTimer::singleShot(10000, parent, [=] { Vault::Tick(controller); });
	Copies::Resume(&controller->session());
	const auto session = &controller->session();
	const auto timer = new QTimer(parent);
	const auto expire = [=] {
		CheckReminders(controller);
		const auto date = Deadline(session);
		if (date > 0 && date <= QDateTime::currentSecsSinceEpoch()
			&& SetGhost(session, false)) controller->showToast(Text("g_ended"));
	};
	QObject::connect(timer, &QTimer::timeout, parent, expire);
	const auto refresh = [=] {
		const auto needed = Deadline(session) > 0 || HasReminders(Id(session->uniqueId()));
		if (needed && !timer->isActive()) timer->start(1000);
		if (!needed) timer->stop();
	};
	Changes() | rpl::on_next(refresh, parent->lifetime());
	ReminderChanges.events() | rpl::on_next(refresh, parent->lifetime());
	refresh();
	const auto shortcut = new QShortcut(parent);
	shortcut->setAutoRepeat(false);
	QObject::connect(shortcut, &QShortcut::activated, parent, [=] { Toggle(session); });
	const auto active = parent->lifetime().make_state<bool>(Mode(session).enabled);
	Value([=](const Settings &) { return Mode(session); }) | rpl::on_next([=](Ghost mode) {
		shortcut->setKey(QKeySequence::fromString(Option("ghost_shortcut").toString(), QKeySequence::PortableText));
		if (!std::exchange(*active, mode.enabled) && mode.enabled) controller->showToast(Summary(mode));
	}, parent->lifetime());
	Trail(session).warnings.events() | rpl::on_next([=] {
		controller->showToast(Text("g_notice"));
	}, parent->lifetime());
}

void GhostPanel(Controller *controller) {
	const auto session = &controller->session();
	controller->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("ghost"));
		const auto mode = Mode(session);
		const auto dates = Deadline(session);
		const auto label = box->addRow(object_ptr<Ui::FlatLabel>(box, Summary(mode), st::boxLabel));
		if (mode.enabled && dates) {
			const auto refresh = [=] {
				const auto left = dates - QDateTime::currentSecsSinceEpoch();
				if (left <= 0) return box->closeBox();
				label->setText(Summary(mode) + u".\n"_q + Text("g_left").arg((left + 59) / 60));
			};
			const auto timer = new QTimer(label);
			QObject::connect(timer, &QTimer::timeout, label, refresh);
			timer->start(1000);
			if (dates > QDateTime::currentSecsSinceEpoch()) refresh();
		}
		const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
		const auto choose = [=](const char *key, qint64 date) {
			Row(list, Text(key), [=] {
				if (!SetGhost(session, true, date)) controller->showToast(Text("failed"));
				box->closeBox();
			});
		};
		const auto now = QDateTime::currentDateTime();
		const auto morning = QDateTime(now.date(), QTime(8, 0));
		choose("g_hour", now.addSecs(3600).toSecsSinceEpoch());
		choose("g_morning", (morning <= now ? morning.addDays(1) : morning).toSecsSinceEpoch());
		choose("g_manual", 0);
		auto names = QStringList();
		const auto prefix = QString::number(session->userId().bare) + '/';
		for (const auto &key : Option("exclusions").toObject().keys()) {
			if (!key.startsWith(prefix)) continue;
			const auto peer = session->data().peerLoaded(PeerId(uint64(key.mid(prefix.size()).toULongLong())));
			names.push_back(peer ? peer->name() : key.mid(prefix.size()));
		}
		const auto details = [=](QString title, QStringList lines) {
			Row(list, title, [=] {
				controller->show(Box([=](BoxPtr info) {
					info->setTitle(rpl::single(title));
					info->addRow(object_ptr<Ui::FlatLabel>(info,
						lines.empty() ? Text("g_none") : lines.join('\n'), st::boxLabel));
					Cancel(info);
				}));
			});
		};
		details(Text("g_except").arg(names.size()), names);
		details(Text("g_trail"), Trail(session).entries);
		box->addRow(object_ptr<Ui::FlatLabel>(box, Phrase("g_limits"), st::boxLabel));
		if (mode.enabled) box->addButton(Phrase("ghost_off"), [=] {
			SetGhost(session, false);
			box->closeBox();
		});
		Cancel(box);
	}));
}

void ArchiveSearch(Ui::RpWidget *parent, Controller *controller, PeerData *peer, int height) {
	const auto name = u"archiveNav"_q;
	const auto id = peer ? peer->id.value : 0;
	if (const auto old = parent->findChild<Ui::RpWidget*>(name)) {
		if (old->property("peer").toULongLong() == id) return;
		delete old;
	}
	if (!peer) return;
	const auto bar = new Ui::RpWidget(parent);
	bar->setObjectName(name);
	bar->setProperty("peer", qulonglong(id));
	bar->hide();
	const auto guard = QPointer<Ui::RpWidget>(bar);
	const auto account = controller->session().uniqueId();
	const auto path = Directory() + u"memo.db"_q;
	crl::async([=] {
		sqlite3 *db = nullptr;
		const auto close = gsl::finally([&] { if (db) sqlite3_close(db); });
		if (sqlite3_open_v2(path.toUtf8().constData(), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) return;
		sqlite3_stmt *stmt = nullptr;
		const auto finish = gsl::finally([&] { sqlite3_finalize(stmt); });
		if (sqlite3_prepare_v2(db, "SELECT mid FROM messages WHERE account=? AND peer=? ORDER BY stamp DESC,mid DESC",
				-1, &stmt, nullptr) != SQLITE_OK) return;
		sqlite3_bind_int64(stmt, 1, account);
		sqlite3_bind_int64(stmt, 2, id);
		const auto ids = std::make_shared<std::vector<MsgId>>();
		while (sqlite3_step(stmt) == SQLITE_ROW) ids->emplace_back(sqlite3_column_int64(stmt, 0));
		if (ids->empty()) return;
		crl::on_main([=] {
			if (!guard) return;
			auto left = 0;
			const auto add = [&](QString title, const char *tip, Fn<void()> action, bool trash = false) {
				const auto button = new QPushButton(title, bar);
				button->setCursor(Qt::PointingHandCursor);
				button->setStyleSheet(u"border:0;color:%1;font-weight:500;"_q.arg(st::windowActiveTextFg->c.name()));
				button->setToolTip(Text(tip));
				auto width = button->fontMetrics().horizontalAdvance(title) + style::ConvertScale(16);
				if (trash) {
					const auto size = st::normalFont->height;
					auto image = TrashIcon(size);
					{
						auto painter = QPainter(&image);
						painter.setCompositionMode(QPainter::CompositionMode_SourceIn);
						painter.fillRect(image.rect(), st::windowActiveTextFg->c);
					}
					button->setIcon(QIcon(QPixmap::fromImage(image)));
					button->setIconSize(QSize(size, size));
					width += size + style::ConvertScale(4);
				}
				button->setGeometry(left, 0, width, height);
				left += width;
				QObject::connect(button, &QPushButton::clicked, bar, crl::guard(controller, std::move(action)));
			};
			add(QString::number(ids->size()), "search_open", [=] { OpenArchive(controller, id); }, true);
			const auto position = std::make_shared<int>(-1);
			for (const auto step : { 1, -1 }) {
				add(step > 0 ? u"↑"_q : u"↓"_q, step > 0 ? "search_prev" : "search_next", [=] {
					const auto count = int(ids->size());
					*position = (*position < 0) ? (step > 0 ? 0 : count - 1) : (*position + count + step) % count;
					auto params = Window::SectionShow(Window::SectionShow::Way::Forward);
					params.silentMissingMessage = true;
					controller->showPeerHistory(PeerId(id), params, (*ids)[*position]);
				});
			}
			parent->widthValue() | rpl::on_next([=](int width) {
				bar->setGeometry(width - left - 4, 0, left, height);
				bar->setVisible(width >= left + style::ConvertScale(96));
			}, bar->lifetime());
		});
	});
}

void OpenArchive(Controller *controller, qint64 peer, QString query) {
	Database().flush();
	controller->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("deleted"));
		box->setWidth(std::min(style::ConvertScale(572), controller->widget()->width() - style::ConvertScale(24)));
		box->addRow(object_ptr<Catalog::Browser>(box, controller, box, peer, query, [=] { Limit(controller); }));
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

::Settings::Type PanelId() {
	return Panel<Page::Home>::Id();
}

void ArchiveAction(Controller *controller, PeerData *peer, const Ui::Menu::MenuCallback &add) {
	add(Text(Locked(peer) ? "chat_unlock" : "chat_lock"),
		crl::guard(controller, [=] { ChangeLock(controller, peer); }), &st::menuIconLock);
	if (Locked(peer)) return;
	add(Text("cc_save"), crl::guard(controller, [=] { Copies::Begin(peer); }), &st::menuIconExport);
	add(Text("exclusions"), crl::guard(controller, [=] {
		controller->show(Box([=](BoxPtr box) {
			box->setTitle(Phrase("exclusions"));
			const auto list = box->addRow(object_ptr<Ui::VerticalLayout>(box));
			const auto id = ExceptionKey(peer);
			for (const auto key : { "read", "typing" }) {
				const auto field = QString::fromLatin1(key);
				const auto current = Option("exclusions").toObject().value(id)
					.toObject().value(field).toString(u"default"_q);
				for (const auto rule : { "default", "never", "always" }) {
					const auto value = QString::fromLatin1(rule);
					Row(list, Text(key) + u" · "_q + Text(rule)
						+ (current == value ? u" ✓"_q : QString()), [=] {
						auto settings = Preferences();
						auto chats = Option("exclusions").toObject();
						auto entry = chats.value(id).toObject();
						if (value == u"default") entry.remove(field);
						else entry.insert(field, value);
						if (entry.isEmpty()) chats.remove(id);
						else chats.insert(id, entry);
						settings.options.insert(u"exclusions"_q, chats);
						Update(controller, settings);
						box->closeBox();
					});
				}
			}
			Cancel(box);
		}));
	}), &st::menuIconNormaGhost);
	for (const auto &[key, icon] : {
		std::pair{ "hidden", &st::menuIconUserHide },
		std::pair{ "disabled", &st::menuIconCancel },
		std::pair{ "notify_deleted", &st::menuIconNotifications },
		std::pair{ "notify_edited", &st::menuIconEdit },
		std::pair{ "notify_online", &st::menuIconWhenOnline },
	}) {
		if (std::string_view(key) == "notify_online"
			&& (!peer->isUser() || peer->isSelf() || !peer->asUser()->isContact())) continue;
		const auto enabled = ChatFlag(peer, key);
		add((enabled ? u"✓  "_q : QString()) + Text(key), crl::guard(controller, [=, key = key] {
			auto s = Preferences();
			auto chats = Option("history_chats").toObject();
			const auto id = ExceptionKey(peer);
			auto entry = chats.value(id).toObject();
			entry.insert(QLatin1String(key), !enabled);
			chats.insert(id, entry);
			s.options.insert(u"history_chats"_q, chats);
			Update(controller, s);
			RefreshFilters();
			if (!enabled && std::string_view(key) == "disabled") controller->showToast(Text("stop_hint"));
		}), icon);
	}
	add(Text("deleted"), crl::guard(controller, [=] {
		Deleted(controller, Id(peer->id.value));
	}), &st::menuIconDelete);
}

} // namespace Memo
