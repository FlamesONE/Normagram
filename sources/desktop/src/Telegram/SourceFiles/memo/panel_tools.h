#pragma once

#include "styles/style_menu_icons.h"
#include "mainwindow.h"
#include "QtCore/QJsonArray"
#include "memo/copy_store.h"
#include "ui/wrap/vertical_layout_reorder.h"
#include "ui/widgets/popup_menu.h"
#include "ui/chat/chat_style.h"
#include "ui/chat/message_bubble.h"
#include "styles/style_chat.h"
#include "styles/style_widgets.h"
#include <QtCore/QJsonDocument>

namespace Memo {

QByteArray Encode(const Settings &settings);

namespace {

using namespace ::Settings::Builder;
using Controller = Window::SessionController;
using BoxPtr = not_null<Ui::GenericBox*>;

QString Alias(QString key) {
	static const auto names = std::map<QString, QString>{
		{ u"media_limit_mb"_q, u"limit"_q }, { u"show_peer_id"_q, u"format"_q },
		{ u"ghost_per_account"_q, u"account"_q }, { u"ghost_shortcut"_q, u"g_shortcut"_q },
		{ u"ghost_accounts"_q, u"ng_accounts"_q }, { u"ghost_until"_q, u"ng_dates"_q },
		{ u"history_chats"_q, u"ng_history_chats"_q }, { u"filter_exclusions"_q, u"manage"_q },
		{ u"shadow_ban"_q, u"banned"_q },
	};
	return names.contains(key) ? names.at(key) : key;
}

QString Words(QString key) {
	static const auto groups = std::vector<std::pair<QStringList, QString>>{
		{ u"enabled quick_ghost hide_online g_panel account"_q.split(' '), u"невидимка призрак инкогнито статус сеть invisible ghost private incognito online"_q },
		{ u"save_deleted deleted clear collapse_deleted deleted_in_preview show_deleted_time"_q.split(' '), u"корзина удалённые удаление архив trash deleted bin archive"_q },
		{ u"save_edits"_q.split(' '), u"редакции правки изменённые история edits versions"_q },
		{ u"save_bots"_q.split(' '), u"роботы бот боты robots bots"_q },
		{ u"save_media folder usage limit"_q.split(' '), u"вложения файлы хранилище место размер память cache space files storage"_q },
		{ u"save_expired save_view_once"_q.split(' '), u"исчезающие таймер одноразовые expired ttl once"_q },
		{ u"save_chat_on_delete cc_title"_q.split(' '), u"копия копии архив сохранить чат backup copy"_q },
		{ u"show_label translucent"_q.split(' '), u"метка видимость прозрачность корзина label opacity"_q },
		{ u"story_view_mode hide_story_views hide_stories"_q.split(' '), u"инкогнито сторис истории stories incognito"_q },
		{ u"confirm_round voice_autoplay voice_resume round_light"_q.split(' '), u"кружок кружки кружка голосовые видеосообщения запись video round voice audio"_q },
		{ u"round_light"_q.split(' '), u"свет экран вспышка яркость brightness flash light"_q },
		{ u"voice_resume"_q.split(' '), u"позиция продолжить запоминать место resume position"_q },
		{ u"voice_autoplay"_q.split(' '), u"автовоспроизведение очередь подряд next queue autoplay"_q },
		{ u"hide_read read_after_reply read_after_poll read_after_reaction"_q.split(' '), u"галочки прочитано прочтение ответы опросы реакции read receipts seen"_q },
		{ u"show_seconds format"_q.split(' '), u"часы секунды время идентификатор id time seconds"_q },
		{ u"hide_typing"_q.split(' '), u"печатает набор текста typing"_q },
		{ u"offline_after_online show_ghost_status"_q.split(' '), u"статус онлайн в сети активность offline status"_q },
		{ u"schedule_messages silent_mode"_q.split(' '), u"отправка отложенные тихо звук расписание schedule silent"_q },
		{ u"g_shortcut"_q.split(' '), u"горячие клавиши сочетание shortcut hotkey"_q },
		{ u"filters_enabled filters_in_chats filter_show create manage banned hide_blocked"_q.split(' '), u"правила скрыть слова спам бан фильтры блокировка regex rules hide blocked"_q },
		{ u"confirm_sticker confirm_gif confirm_voice confirm_round"_q.split(' '), u"подтверждение отправки спросить confirm send"_q },
		{ u"recent_stickers_limit frequent_stickers only_added_stickers hide_greeting_sticker confirm_sticker"_q.split(' '), u"наклейки стикеры эмодзи стикерпак stickers emoji"_q },
		{ u"hide_ads hide_similar_channels hide_premium_status hide_all_chats_folder hide_stories"_q.split(' '), u"скрыть убрать внешний вид список hide appearance"_q },
		{ u"beacon_words beacon_muted keep_deleted_notification"_q.split(' '), u"уведомления маячок слова тишина звук удаление notification keyword alert mute"_q },
		{ u"unanswered_hours chat_drafts"_q.split(' '), u"давно без ответа черновик черновики напоминание drafts reply"_q },
		{ u"message_menu msg_notes"_q.split(' '), u"заметки сообщения действия меню заметка notes actions menu"_q },
		{ u"bubble_width bubble_radius avatar_radius compact_chats account_accents"_q.split(' '), u"пузырь ширина скругление аватар цвет размер список appearance accent radius size width compact"_q },
		{ u"deleted_opacity deleted_mark"_q.split(' '), u"удалённые метка прозрачность корзина opacity label deleted"_q },
		{ u"original_look"_q.split(' '), u"иконка значок название маскировка телеграм dock icon name telegram disguise"_q },
		{ u"night_schedule night_start night_end"_q.split(' '), u"ночная тёмная тема расписание schedule night dark"_q },
		{ u"tray_ghost tray_stream tray_recent stream_mode jump_box"_q.split(' '), u"стример показ экрана трей сочетание streamer tray capture shortcuts"_q },
		{ u"backup_save backup_load backup_check weekly"_q.split(' '), u"резервная копия база восстановление история перенос backup restore transfer"_q },
		{ u"ng_changed ng_presets ng_intro export import"_q.split(' '), u"изменённые наборы настройки перенос файл знакомство settings presets transfer file"_q },
	};
	auto result = key;
	for (const auto &[keys, words] : groups) {
		if (keys.contains(key)) result += ' ' + words;
	}
	return result;
}

QStringList Terms(QString text) {
	auto words = text.toCaseFolded().replace(u'ё', u'е').split(
		QRegularExpression(u"[^\\p{L}\\p{N}]+"_q), Qt::SkipEmptyParts);
	static const auto endings = QRegularExpression(
		u"(иями|ами|ями|ого|его|ому|ему|ыми|ими|ую|ая|яя|ые|ие|ий|ой|ый|ов|ев|ам|ям|ах|ях|ом|ем|ы|и|а|я|у|ю|е|о|ь)$"_q);
	for (auto &word : words) {
		const auto match = endings.match(word);
		if (match.hasMatch() && match.capturedStart() >= 4) word.truncate(match.capturedStart());
	}
	return words;
}

auto Entries(Controller *c) {
	auto rows = SearchRegistry::Instance().collectAll(&c->session());
	std::erase_if(rows, [](const SearchEntry &row) { return !row.id.startsWith(u"normagram/"); });
	return rows;
}

bool Jump(Controller *c, QString key) {
	if (!c || key.isEmpty() || key.contains('/')) return false;
	const auto id = u"normagram/"_q + Alias(key);
	for (const auto &entry : Entries(c)) {
		if (entry.id == id) {
			c->setHighlightControlId(id);
			c->showSettings(entry.section);
			return true;
		}
	}
	return false;
}

rpl::producer<bool> Search(SectionBuilder &b) {
	const auto container = b.container();
	if (!container) return nullptr;
	const auto c = b.controller();
	const auto field = container->add(object_ptr<Ui::InputField>(
		container, st::settingsDeviceName, Phrase("ng_hint")), st::boxRowPadding);
	field->setObjectName(u"normagram-search"_q);
	const auto results = container->add(object_ptr<Ui::VerticalLayout>(container));
	const auto index = results->lifetime().make_state<std::vector<SearchEntry>>();
	field->changes() | rpl::on_next([=] {
		results->clear();
		const auto terms = Terms(field->getLastText());
		if (terms.empty()) return;
		if (index->empty()) *index = Entries(c);
		for (const auto &entry : *index) {
			const auto key = entry.id.mid(10);
			if (key.contains('/')) continue;
			const auto text = Terms(entry.title + ' ' + entry.keywords.join(' ') + ' ' + Words(key));
			if (!ranges::all_of(terms, [&](const QString &word) { return ranges::any_of(text, [&](const QString &candidate) { return candidate.startsWith(word); }); })) continue;
			const auto row = ::Settings::AddButtonWithLabel(results, rpl::single(entry.title),
				rpl::single(SearchRegistry::Instance().sectionTitle(entry.section)), st::settingsButton, { RowIcon(key.toLatin1().constData()) });
			row->addClickHandler([=] { Jump(c, key); });
		}
		if (!results->count()) results->add(object_ptr<Ui::FlatLabel>(results, Text("ng_search_none"), st::boxLabel), st::boxRowPadding);
	}, field->lifetime());
	return rpl::single() | rpl::then(field->changes()) | rpl::map([=] {
		return Terms(field->getLastText()).empty();
	}) | rpl::distinct_until_changed();
}

auto Json(const Settings &s) {
	return QJsonDocument::fromJson(Encode(s)).object();
}

using Diff = std::vector<std::pair<QString, QString>>;
Diff Differences(QJsonObject a, QJsonObject b) {
	auto result = Diff();
	for (auto i = b.begin(); i != b.end(); ++i) {
		if (i.value() == a.value(i.key())) continue;
		if (i.key() == u"ghost") {
			const auto nested = Differences(a.value(i.key()).toObject(), i.value().toObject());
			result.insert(result.end(), nested.begin(), nested.end());
		} else {
			const auto value = i->isBool() ? Text(i->toBool() ? "ng_on" : "ng_off")
				: i->isDouble() ? QString::number(i->toInteger())
				: i->isString() ? (i->toString().isEmpty() ? Text("v_empty")
					: (i.key() == u"ghost_shortcut" || i.key() == u"beacon_words" || i.key() == u"deleted_mark") ? i->toString().left(48) : Text(i->toString().toLatin1().constData()))
				: i->isArray() ? QString::number(i->toArray().size())
				: QString::number(i->toObject().size());
			result.emplace_back(Alias(i.key()), value);
		}
	}
	return result;
}

void Preview(Controller *c, Diff diff, const char *title, Fn<void()> apply = nullptr) {
	auto sections = std::map<QString, QString>();
	for (const auto &entry : Entries(c)) {
		sections[entry.id.mid(10)] = SearchRegistry::Instance().sectionTitle(entry.section);
	}
	c->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase(apply ? "ng_changes" : "ng_changed"));
		auto groups = std::map<QString, Diff>();
		for (const auto &[key, value] : diff) {
			const auto section = sections.contains(key) ? sections.at(key) : Text("home");
			groups[section].emplace_back(key, value);
		}
		for (const auto &[section, rows] : groups) {
			box->addRow(object_ptr<Ui::FlatLabel>(box, section, st::boxLabel));
			for (const auto &[key, value] : rows) {
				const auto row = ::Settings::AddButtonWithLabel(box->verticalLayout(),
					rpl::single(Text(key.toLatin1().constData())), rpl::single(value), st::settingsButton, { RowIcon(key.toLatin1().constData()) });
				row->setAttribute(Qt::WA_TransparentForMouseEvents);
			}
		}
		if (apply) box->addButton(Phrase(title), [=] { box->closeBox(); apply(); });
		box->addButton(Phrase(apply ? "cancel" : "info_close"), [=] { box->closeBox(); });
	}));
}

void Confirm(Controller *c, const Settings &target, const char *title, bool undo) {
	const auto before = ExportSettings();
	const auto diff = Differences(Json(Preferences()), Json(target));
	if (diff.empty()) {
		c->showToast(Text("ng_same"));
		return;
	}
	Preview(c, diff, title, crl::guard(c, [=] {
			if (ExportSettings() != before || !SaveSettings(target)) {
				c->showToast(Text("failed"));
				return;
			}
			if (undo) c->show(Box([=](BoxPtr box) {
				box->setTitle(Phrase("ng_applied"));
				box->addLeftButton(Phrase("arc_undo"), [=] {
					if (!ImportSettings(before)) c->showToast(Text("failed"));
					box->closeBox();
				});
				box->addButton(Phrase("ng_intro_done"), [=] { box->closeBox(); });
			}));
	}));
}

Settings Preset(int choice) {
	auto s = Preferences();
	if (!choice) {
		const auto previous = s;
		s = {};
		s.filters = previous.filters;
		s.shadowBan = previous.shadowBan;
		s.accounts = previous.accounts;
		for (const auto key : { u"history_chats"_q, u"exclusions"_q, u"save_view_once"_q, u"beacon_words"_q }) {
			if (previous.options.contains(key)) s.options.insert(key, previous.options.value(key));
		}
		s.saveDeleted = s.saveEdits = s.saveBots = s.saveMedia = s.filtersEnabled = false;
		s.ghost.stories = StoryMode::Open;
	} else {
		const auto set = [=](Ghost &mode) {
			mode.enabled = mode.hide_read = mode.hide_typing = mode.hide_online = mode.hide_story_views = true;
			mode.read_after_reply = mode.read_after_poll = mode.read_after_reaction = false;
			mode.stories = StoryMode::Incognito;
		};
		set(s.ghost);
		for (auto &[id, mode] : s.accounts) set(mode);
		if (choice == 2) {
			for (const auto &[name, field] : Fields) s.*field = true;
			s.options.insert(u"show_deleted_time"_q, true);
		}
	}
	return s;
}

void Onboard(Controller *c) {
	c->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("ng_intro"));
		for (const auto key : { "ng_intro_history", "ng_intro_privacy", "ng_intro_look" }) {
			box->addRow(object_ptr<Ui::FlatLabel>(box, Text(key), st::boxLabel));
		}
		box->addLeftButton(Phrase("ng_skip"), [=] { box->closeBox(); });
		box->addButton(Phrase("ng_intro_done"), [=] { box->closeBox(); });
	}));
}

void ResetOne(Ui::SettingsButton *button, Controller *c, QString key) {
	if (!button) return;
	button->setContextMenuPolicy(Qt::CustomContextMenu);
	QObject::connect(button, &QWidget::customContextMenuRequested, button, [=](QPoint point) {
		const auto defaults = Json(Settings());
		auto current = Json(Preferences());
		const auto name = key == u"account" ? u"ghost_per_account"_q : key;
		if (defaults.contains(name)) {
			if (current.value(name) == defaults.value(name)) return;
			current.insert(name, defaults.value(name));
		} else {
			const auto initial = defaults.value(u"ghost"_q).toObject();
			if (!initial.contains(name)) return;
			const auto per = Preferences().perAccount;
			const auto who = QString::number(c->session().userId().bare);
			auto accounts = current.value(u"ghost_accounts"_q).toObject();
			auto profile = (per && accounts.contains(who)) ? accounts.value(who).toObject() : current.value(u"ghost"_q).toObject();
			if (profile.value(name) == initial.value(name)) return;
			profile.insert(name, initial.value(name));
			if (per) {
				accounts.insert(who, profile);
				current.insert(u"ghost_accounts"_q, accounts);
			} else {
				current.insert(u"ghost"_q, profile);
			}
		}
		const auto menu = new Ui::PopupMenu(button, st::popupMenuWithIcons);
		menu->setAttribute(Qt::WA_DeleteOnClose);
		menu->addAction(Text("ng_reset_one"), [=] {
			if (!ImportSettings(QJsonDocument(current).toJson())) c->showToast(Text("failed"));
		}, &st::menuIconRestore);
		menu->popup(button->mapToGlobal(point));
	});
}

void MenuOrder(Controller *c) {
	c->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("message_menu"));
		box->setWidth(std::min(style::ConvertScale(680), c->widget()->width() - style::ConvertScale(24)));
		box->addRow(object_ptr<Ui::FlatLabel>(box, Text("msg_order"), st::boxLabel));
		const auto area = box->addRow(object_ptr<Ui::RpWidget>(box), style::margins());
		const auto list = Ui::CreateChild<Ui::VerticalLayout>(area);
		const auto preview = Ui::CreateChild<Ui::VerticalLayout>(area);
		const auto order = list->lifetime().make_state<QJsonArray>(Option("message_menu").toArray());
		const auto refresh = [=] {
			preview->clear();
			for (const auto entry : *order) {
				const auto key = entry.toString();
				if (key.startsWith('-')) continue;
				const auto row = ::Settings::AddButtonWithIcon(preview,
					rpl::single(Text(key.toLatin1().constData()) + (key == u"msg_more" ? u"  ›"_q : QString())),
					st::settingsButton, { RowIcon(key.toLatin1().constData()) });
				row->setAttribute(Qt::WA_TransparentForMouseEvents);
				if (key == u"msg_more") break;
			}
			if (Option("message_menu").toArray() == *order) return;
			auto settings = Preferences();
			settings.options.insert(u"message_menu"_q, *order);
			if (!SaveSettings(settings)) c->showToast(Text("failed"));
		};
		for (const auto entry : *order) {
			const auto name = entry.toString();
			const auto key = name.startsWith('-') ? name.mid(1) : name;
			const auto row = ::Settings::AddButtonWithIcon(list,
				rpl::single(u"≡   "_q + Text(key.toLatin1().constData())), st::settingsButton, { RowIcon(key.toLatin1().constData()) });
			if (key == u"msg_more") continue;
			row->toggleOn(rpl::single(!name.startsWith('-')));
			row->toggledChanges() | rpl::on_next([=](bool checked) {
				for (auto i = 0; i < order->size(); ++i) {
					const auto old = order->at(i).toString();
					if (old == key || old == '-' + key) (*order)[i] = checked ? key : '-' + key;
				}
				refresh();
			}, row->lifetime());
		}
		using Reorder = Ui::VerticalLayoutReorder;
		const auto reorder = area->lifetime().make_state<Reorder>(list);
		reorder->updates() | rpl::on_next([=](Reorder::Single event) {
			if (event.state != Reorder::State::Applied) return;
			const auto entry = order->takeAt(event.oldPosition);
			order->insert(event.newPosition, entry);
			refresh();
		}, area->lifetime());
		reorder->start();
		area->widthValue() | rpl::on_next([=](int width) {
			const auto split = width * 59 / 100;
			list->resizeToWidth(split);
			preview->resizeToWidth(width - split);
			preview->move(split, 0);
			area->resize(width, list->height());
		}, area->lifetime());
		refresh();
		box->addButton(Phrase("info_close"), [=] { box->closeBox(); });
	}));
}

void Example(SectionBuilder &b) {
	if (!b.container()) return;
	const auto c = b.controller();
	const auto widget = b.container()->add(object_ptr<Ui::RpWidget>(b.container()));
	widget->resize(1, style::ConvertScale(92));
	Changes() | rpl::on_next([=] { widget->update(); }, widget->lifetime());
	widget->paintRequest() | rpl::on_next([=] {
		auto p = QPainter(widget);
		p.fillRect(widget->rect(), st::windowBgOver);
		const auto rect = widget->rect().adjusted(22, 10, -22, -10);
		using R = Ui::BubbleCornerRounding;
		Ui::PaintBubble(p, Ui::SimpleBubble{ .st = c->chatStyle(), .geometry = rect,
			.outerWidth = widget->width(), .outbg = true, .rounding = { R::Large, R::Large, R::Large, R::Tail } });
		p.setPen(st::windowFg->c);
		p.setFont(st::normalFont->f);
		p.drawText(rect.adjusted(12, 9, -12, -8), Qt::AlignTop, Text("ng_try"));
		p.setFont(st::normalFont->f);
		p.setPen(st::windowSubTextFg->c);
		p.drawText(rect.adjusted(12, 6, -12, -9), Qt::AlignRight | Qt::AlignBottom,
			QTime::currentTime().toString(Preferences().seconds ? u"HH:mm:ss"_q : u"HH:mm"_q));
	}, widget->lifetime());
}

} // namespace
} // namespace Memo
