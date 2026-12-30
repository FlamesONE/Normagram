#include "styles/style_menu_icons.h"
#include "boxes/peer_list_box.h"
#include "boxes/peer_list_controllers.h"
#include "ui/text/text_utilities.h"
#include "ui/toast/toast.h"
#include "ranges"
#include "memo/filter_tools.h"
#include "memo/chats.h"
#include "history/view/history_view_element.h"
#include "window/window_controller.h"
#include "core/application.h"
#include "lang/lang_keys.h"
#include "QtCore/QTimer"
#include "QtGui/QPainter"
#include "QtGui/QGuiApplication"
#include "QtGui/QClipboard"
#include "ui/image/image.h"
#include "data/data_document_media.h"
#include "memo/sticker_log.h"
#include "memo/once.h"
#include "memo/timeline.h"
#include "memo/menu.h"
#include "memo/rules.h"

#include "boxes/abstract_box.h"
#include "data/data_document.h"
#include "data/data_chat_filters.h"
#include "data/data_groups.h"
#include "data/data_peer.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_session.h"
#include "memo/strings.h"
#include "settings/settings_common.h"
#include "ui/boxes/confirm_box.h"
#include "ui/layers/generic_box.h"
#include "ui/widgets/buttons.h"
#include "ui/widgets/checkbox.h"
#include "ui/widgets/fields/input_field.h"
#include "ui/widgets/labels.h"
#include "ui/widgets/popup_menu.h"
#include "ui/wrap/vertical_layout.h"
#include "window/window_session_controller.h"
#include "styles/style_boxes.h"
#include "styles/style_layers.h"
#include "styles/style_settings.h"

#include <QtCore/QElapsedTimer>
#include <QtCore/QTimer>

namespace Memo {
namespace {

using BoxPtr = not_null<Ui::GenericBox*>;
rpl::event_stream<> Layout;
auto Revealed = std::set<const HistoryItem*>();
auto Matches = std::map<const HistoryItem*, bool>();

qint64 DialogId(PeerId peer) {
	const auto bare = qint64(peer.value & PeerId::kChatTypeMask);
	return peerIsChannel(peer) ? -1000000000000LL - bare
		: peerIsChat(peer) ? -bare : bare;
}

bool Match(HistoryItem *item) {
	const auto &s = Preferences();
	const auto author = item->from();
	if ((s.hideBlocked && author->isBlocked()) || s.shadowBan.contains(DialogId(author->id))) {
		return true;
	}
	if (s.filters.empty()) {
		return false;
	}
	const auto peer = DialogId(item->history()->peer->id);
	const auto text = item->originalText().text;
	auto timer = QElapsedTimer();
	timer.start();
	for (const auto &[key, rule] : s.filters) {
		if (!AppliesToChat(rule.enabled, rule.peer, peer, rule.exclusions.contains(peer))) {
			continue;
		}
		if (timer.hasExpired(4)) {
			break;
		}
		const auto result = rule.bounded.match(text);
		if (timer.hasExpired(4)) {
			break;
		}
		if (HideMatch(result.isValid(), result.hasMatch(), rule.reversed)) {
			return true;
		}
	}
	return false;
}

bool Commit(const Settings &s) {
	if (SaveSettings(s)) {
		return true;
	}
	Ui::show(Ui::MakeInformBox(Text("failed")));
	return false;
}

} // namespace

std::vector<Data::ChatFilter> VisibleFolders(const std::vector<Data::ChatFilter> &list) {
	auto result = list;
	if (Preferences().allChats && result.size() > 1) {
		std::erase_if(result, [](const auto &filter) { return !filter.id(); });
	}
	return result;
}

QString PeerSuffix(PeerId peer) {
	const auto format = Preferences().showPeerId;
	return (format == u"off"_q) ? QString()
		: u" · "_q + QString::number(format == u"telegram"_q
			? qint64(peer.value & PeerId::kChatTypeMask) : DialogId(peer));
}

bool Filtered(HistoryItem *item) {
	if (Once::Replaced(item)) return true;
	if (Once::Retained(item)) return false;
	if (item->isLocal() && Original(item)) return FoldCount(item) < 0 || ChatFlag(item->history()->peer, "hidden");
	const auto &s = Preferences();
	if ((s.ads && item->isSponsored()) || (s.similar && item->showSimilarChannels())) {
		return true;
	}
	if (!s.filtersEnabled || !s.filtersInChats
		|| (s.filters.empty() && s.shadowBan.empty() && !s.hideBlocked)
		|| !item->isRegular() || item->isService()) {
		return false;
	}
	const auto [i, inserted] = Matches.try_emplace(item, false);
	if (inserted) {
		if (const auto group = item->history()->owner().groups().find(item)) {
			i->second = ranges::any_of(group->items, [](const auto &part) { return Match(part); });
		} else {
			i->second = Match(item);
		}
	}
	return i->second && !Revealed.contains(item);
}

int FilterCount(HistoryItem *item) {
	if (!item->isRegular() || !Enabled("filter_show") || !Filtered(item)) return 0;
	const auto view = item->mainView();
	if (!view || view->isHiddenByGroup()) return 0;
	const auto previous = view->previousInBlocks();
	if (previous && previous->data()->isRegular() && Filtered(previous->data())) return -1;
	auto count = 0;
	for (auto v = view; v && v->data()->isRegular() && Filtered(v->data()); v = v->nextInBlocks()) ++count;
	return count;
}

bool Hidden(HistoryItem *item) {
	return Filtered(item) && FilterCount(item) <= 0;
}

ClickHandlerPtr RevealLink(HistoryItem *item) {
	const auto id = item->fullId();
	const auto session = &item->history()->session();
	return std::make_shared<LambdaClickHandler>(crl::guard(session, [=] {
		const auto start = session->data().message(id);
		if (!start) return;
		for (auto v = start->mainView(); v && v->data()->isRegular() && Filtered(v->data()); v = v->nextInBlocks()) {
			Revealed.insert(v->data());
			session->data().requestItemResize(v->data());
		}
		RefreshLayout();
	}));
}

void Invalidate(const HistoryItem *item) {
	Matches.erase(item);
	Revealed.erase(item);
}

void RefreshFilters() {
	Matches.clear();
	Revealed.clear();
	RefreshLayout();
}

rpl::producer<> LayoutChanges() {
	return Layout.events();
}

void RefreshLayout() {
	static auto pending = false;
	if (!pending) {
		pending = true;
		QTimer::singleShot(0, [] {
			pending = false;
			Layout.fire({});
		});
	}
}

bool ConfirmDocument(DocumentData *document) {
	return document && (document->sticker()
		? Preferences().sticker
		: document->isGifv() && Preferences().gif);
}

void ConfirmSend(Fn<void()> send) {
	Ui::show(Ui::MakeConfirmBox({ .text = Text("send"), .confirmed = std::move(send) }));
}

void StickerActions(Ui::PopupMenu *menu, DocumentData *document, Fn<void()> changed) {
	const auto id = document->id;
	auto &log = StickerHistory(document->session());
	const auto pinned = log.pins.contains(id);
	const auto weak = base::make_weak(&document->session());
	menu->addAction(Text(pinned ? "st_unpin" : "st_pin"), [=] {
		if (!weak) return;
		auto &log = StickerHistory(*weak);
		if (!log.pins.removeAll(id)) {
			if (log.pins.size() >= 20) {
				Ui::show(Ui::MakeInformBox(Text("st_limit")));
				return;
			}
			log.pins.push_front(id);
		}
		log.save();
		changed();
	}, pinned ? &st::menuIconUnpin : &st::menuIconPin);
	menu->addAction(Text("st_tag"), [=] {
		if (!weak) return;
		Ui::show(Box([=](BoxPtr box) {
			box->setTitle(Phrase("st_tag"));
			const auto input = box->addRow(object_ptr<Ui::InputField>(box, st::settingsDeviceName,
				Phrase("st_tag"), StickerHistory(*weak).tags.value(id)));
			box->addButton(Phrase("st_save"), [=] {
				if (!weak) return;
				auto &log = StickerHistory(*weak);
				const auto tag = input->getLastText().trimmed().left(128);
				if (tag.isEmpty()) log.tags.remove(id);
				else log.tags[id] = tag;
				log.save();
				box->closeBox();
			});
		}));
	}, &st::menuIconTagAdd);
	const auto media = document->createMediaView();
	media->checkStickerSmall();
	menu->addAction(Text("arc_copy"), [=] {
		if (!weak) return;
		const auto large = media->getStickerLargeNow();
		if (const auto image = large ? large : media->getStickerSmall()) {
			QGuiApplication::clipboard()->setImage(image->original());
		}
	}, &st::menuIconCopy);
	if (log.local.contains(id)) menu->addAction(Text("st_only"), [] {}, &st::menuIconInfo)->setEnabled(false);
}

void ConfirmSend(DocumentData *document, Fn<void()> send) {
	if (!document || !document->sticker()) return ConfirmSend(std::move(send));
	static auto active = std::set<DocumentData*>();
	if (!active.insert(document).second) return;
	const auto media = document->createMediaView();
	media->checkStickerLarge();
	Ui::show(Box([=](BoxPtr box) {
		box->lifetime().add([=] { active.erase(document); });
		box->setTitle(Phrase("send"));
		const auto area = box->addRow(object_ptr<Ui::RpWidget>(box));
		area->resize(1, style::ConvertScale(144));
		area->paintRequest() | rpl::on_next([=] {
			auto p = QPainter(area);
			const auto large = media->getStickerLargeNow();
			if (const auto image = large ? large : media->getStickerSmall()) {
				const auto size = image->original().size().scaled(area->size(), Qt::KeepAspectRatio);
				p.drawImage(QRect(QPoint((area->width() - size.width()) / 2, 0), size), image->original());
			}
		}, area->lifetime());
		document->session().downloaderTaskFinished() | rpl::on_next([=] { area->update(); }, area->lifetime());
		const auto done = std::make_shared<bool>(false);
		box->addButton(Phrase("send_story"), [=] {
			if (std::exchange(*done, true)) return;
			box->closeBox();
			send();
		});
		box->addButton(tr::lng_cancel(), [=] { box->closeBox(); });
	}));
}

void QuickRule(Ui::PopupMenu *menu, HistoryItem *item, QString text) {
	if (!item || text.trimmed().isEmpty() || text.size() > 2048) return;
	const auto peer = DialogId(item->history()->peer->id);
	menu->addAction(Text("filter_hide"), [=] {
		auto rule = Filter();
		rule.peer = peer;
		EditRule(rule, text.trimmed());
	}, &st::menuIconTagFilter);
}

QString Expression(QString text, bool regex) {
	if (regex || text.isEmpty()) return text;
	return u"\\Q"_q + text.replace(u"\\E"_q, u"\\E\\\\E\\Q"_q) + u"\\E"_q;
}

QString Literal(const Filter &rule) {
	const auto text = rule.expression.pattern();
	if (!text.startsWith(u"\\Q") || !text.endsWith(u"\\E")) return {};
	const auto value = text.mid(2, text.size() - 4).replace(u"\\E\\\\E\\Q"_q, u"\\E"_q);
	return Expression(value, false) == text && !value.contains(u"\\E") ? value : QString();
}

void EditRule(Filter filter, QString initial) {
	Ui::show(Box([=](BoxPtr box) {
		box->setTitle(Phrase(filter.id ? "manage" : "create"));
		const auto field = [&](const char *key, QString value) {
			return box->addRow(object_ptr<Ui::InputField>(
				box, st::settingsDeviceName, Phrase(key), value));
		};
		const auto check = [&](const char *key, bool checked) {
			return box->addRow(object_ptr<Ui::Checkbox>(
				box, Phrase(key), checked, st::defaultBoxCheckbox), st::boxRowPadding);
		};
		const auto literal = Literal(filter);
		const auto pattern = field("filter_phrase", !filter.id ? initial : literal.isEmpty() ? filter.expression.pattern() : literal);
		const auto error = box->addRow(object_ptr<Ui::FlatLabel>(box, st::boxLabel));
		const auto window = Core::App().activeWindow();
		const auto c = window ? window->sessionController() : nullptr;
		if (!c) return;
		const auto scope = box->lifetime().make_state<Filter>(filter);
		const auto changed = box->lifetime().make_state<rpl::event_stream<>>();
		const auto name = [=](qint64 id) {
			const auto peer = id < -1000000000000LL ? peerFromChannel(ChannelId(-1000000000000LL - id))
				: id < 0 ? peerFromChat(ChatId(-id)) : peerFromUser(UserId(id));
			const auto data = c->session().data().peerLoaded(peer);
			return data && !data->name().isEmpty() ? data->name() : Text("unknown_chat");
		};
		for (const auto exceptions : { false, true }) {
			auto label = changed->events_starting_with({}) | rpl::map([=] {
				if (!exceptions) return scope->peer ? name(scope->peer) : Text("where_all");
				auto names = QStringList();
				for (const auto id : scope->exclusions) names.push_back(name(id));
				return names.empty() ? Text("where_none") : names.join(u", "_q);
			});
			const auto button = ::Settings::AddButtonWithLabel(box->verticalLayout(),
				Phrase(exceptions ? "where_except" : "where"), std::move(label), st::settingsButtonNoIcon);
			button->addClickHandler([=] {
				const auto picker = std::make_shared<base::weak_qptr<Ui::BoxContent>>();
				const auto select = [=, weak = QPointer<Ui::GenericBox>(box.get())](qint64 id) {
					if (!weak) return;
					if (!exceptions) scope->peer = id;
					else if (!id) scope->exclusions.clear();
					else if (!scope->exclusions.erase(id)) scope->exclusions.insert(id);
					changed->fire({});
					if (const auto layer = picker->get()) layer->closeBox();
				};
				*picker = c->show(Box<PeerListBox>(std::make_unique<ChooseRecipientBoxController>(
					&c->session(), [=](not_null<Data::Thread*> thread) { select(DialogId(thread->peer()->id)); },
					[](not_null<Data::Thread*> thread) { return !Locked(thread->peer()); }),
					[=](not_null<PeerListBox*> list) {
						list->setTitle(Phrase(exceptions ? "where_except" : "where"));
						list->addButton(Phrase(exceptions ? "where_clear" : "where_all"), [=] { select(0); });
						list->addButton(Phrase("cancel"), [=] { list->closeBox(); });
					}), Ui::LayerOption::KeepOther);
			});
		}
		const auto enabled = check("active", filter.enabled);
		const auto ignore = check("ignore", !filter.id || filter.expression.patternOptions().testFlag(
			QRegularExpression::CaseInsensitiveOption));
		const auto advanced = check("filter_advanced", filter.reversed || (filter.id && literal.isEmpty()));
		const auto regex = check("pattern", filter.id && literal.isEmpty());
		const auto reverse = check("reverse", filter.reversed);
		const auto expand = [=] {
			regex->setVisible(advanced->checked());
			reverse->setVisible(advanced->checked());
		};
		advanced->checkedChanges() | rpl::on_next(expand, box->lifetime());
		expand();
		const auto preview = box->addRow(object_ptr<Ui::FlatLabel>(box, st::boxLabel));
		const auto matches = box->lifetime().make_state<QStringList>();
		const auto inspect = ::Settings::AddButtonWithIcon(box->verticalLayout(),
			Phrase("filter_matches"), st::settingsButtonNoIcon);
		inspect->addClickHandler([=] {
			Ui::show(Box([values = *matches](BoxPtr details) {
				details->setTitle(Phrase("filter_matches"));
				for (const auto &value : values) details->addRow(object_ptr<Ui::FlatLabel>(details, value, st::boxLabel));
				details->addButton(Phrase("info_close"), [=] { details->closeBox(); });
			}));
		});
		const auto save = box->addButton(Phrase("save"), [=] {
			auto rule = filter;
			auto s = Preferences();
			if (!rule.id) {
				rule.id = QDateTime::currentMSecsSinceEpoch();
				while (s.filters.contains(rule.id)) ++rule.id;
			}
			rule.peer = scope->peer;
			rule.exclusions = scope->exclusions;
			rule.expression = QRegularExpression(Expression(pattern->getLastText(), regex->checked()));
			if (ignore->checked()) {
				rule.expression.setPatternOptions(QRegularExpression::CaseInsensitiveOption);
			}
			if (!PrepareRule(rule)) {
				pattern->showError();
				error->setText(rule.expression.isValid() ? Text("invalid_input") : rule.expression.errorString());
				return;
			}
			rule.enabled = enabled->checked();
			rule.reversed = reverse->checked();
			s.filters[rule.id] = rule;
			if (Commit(s)) box->closeBox();
		});
		const auto peer = c ? c->activeChatCurrent().peer() : nullptr;
		const auto samples = box->lifetime().make_state<QStringList>();
		if (peer && !Locked(peer)) {
			const auto h = peer->owner().history(peer);
			for (auto &block : h->blocks | std::views::reverse) {
				for (auto &view : block->messages | std::views::reverse) {
					if (view->data()->isRegular() && !view->data()->isService()) samples->push_back(view->data()->originalText().text);
					if (samples->size() == 200) break;
				}
				if (samples->size() == 200) break;
			}
		}
		const auto update = [=] {
			matches->clear();
			auto rule = Filter();
			const auto raw = pattern->getLastText();
			rule.expression = QRegularExpression(Expression(raw, regex->checked()),
				ignore->checked() ? QRegularExpression::CaseInsensitiveOption : QRegularExpression::NoPatternOption);
			const auto target = scope->peer;
			const auto excluded = peer && scope->exclusions.contains(DialogId(peer->id));
			const auto ready = PrepareRule(rule) && !raw.trimmed().isEmpty();
			save->setDisabled(!ready);
			const auto pos = rule.expression.patternErrorOffset();
			const auto open = raw.lastIndexOf('(');
			const auto bracket = open >= 0 && open > raw.lastIndexOf(')');
			error->setText(ready || raw.isEmpty() ? QString() : pos < 0 ? Text("invalid_input")
				: Text(bracket ? "filter_bracket" : "filter_bad").arg(bracket ? open + 1 : pos + 1));
			if (ready && peer && AppliesToChat(enabled->checked(), target, DialogId(peer->id), excluded)) {
				for (const auto &text : *samples) {
					const auto m = rule.bounded.match(text);
					if (HideMatch(m.isValid(), m.hasMatch(), reverse->checked())) matches->push_back(
						text.isEmpty() ? Text("filter_media") : text.simplified().left(300));
				}
			}
			inspect->setVisible(!matches->isEmpty());
			preview->setText(samples->isEmpty() ? Text("filter_nodata")
				: Text("filter_live").arg(matches->size()).arg(samples->size())
					+ (matches->size() * 2 > samples->size() ? '\n' + Text("filter_most") : QString()));
		};
		changed->events() | rpl::on_next(update, box->lifetime());
		pattern->changes() | rpl::on_next(update, box->lifetime());
		for (const auto flag : { regex, enabled, ignore, reverse }) flag->checkedChanges() | rpl::on_next(update, box->lifetime());
		update();
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void ManageRules(Window::SessionController *controller) {
	controller->show(Box([=](BoxPtr box) {
		box->setTitle(Phrase("manage"));
		const auto &s = Preferences();
		if (s.filters.empty()) {
			box->addRow(object_ptr<Ui::FlatLabel>(box, Phrase("none"), st::boxLabel));
		}
		for (const auto &[id, rule] : s.filters) {
			::Settings::AddButtonWithIcon(box->verticalLayout(),
				rpl::single((rule.enabled ? QString() : u"Ⅱ  "_q) + (Literal(rule).isEmpty() ? rule.expression.pattern() : Literal(rule))), st::settingsButton
			)->addClickHandler([=] {
				const auto menu = new Ui::PopupMenu(box, st::popupMenuWithIcons);
				const auto edit = [=](Filter changed) {
					auto current = Preferences();
					current.filters[id] = changed;
					if (Commit(current)) box->closeBox();
				};
				menu->addAction(Text(rule.enabled ? "filter_pause" : "filter_resume"), [=] {
					auto copy = rule;
					copy.enabled = !copy.enabled;
					edit(copy);
				}, rule.enabled ? &st::menuIconMute : &st::menuIconUnmute);
				menu->addAction(Text("filter_edit"), [=] { box->closeBox(); EditRule(rule, {}); }, &st::menuIconEdit);
				if (const auto peer = controller->activeChatCurrent().peer()) {
					const auto chat = DialogId(peer->id);
					menu->addAction(Text(rule.exclusions.contains(chat) ? "filter_include" : "filter_except"), [=] {
						auto copy = rule;
						if (!copy.exclusions.erase(chat)) copy.exclusions.insert(chat);
						edit(copy);
					}, &st::menuIconChatBubble);
				}
				menu->addAction(Text("remove"), [=] {
					auto current = Preferences();
					current.filters.erase(id);
					if (!Commit(current)) return;
					box->closeBox();
					controller->showToast({
						.text = Ui::Text::Link(Text("filter_removed") + u" · "_q + Text("arc_undo")),
						.filter = [=](const auto &...) {
							auto restored = Preferences();
							if (restored.filters.emplace(id, rule).second) Commit(restored);
							return false;
						},
						.duration = 5000,
					});
				}, &st::menuIconDelete);
				menu->popup(QCursor::pos());
			});
		}
		box->addButton(Phrase("create"), [=] { box->closeBox(); EditRule({}, {}); });
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void ManageBans(Window::SessionController *controller) {
	controller->show(Box([](BoxPtr box) {
		box->setTitle(Phrase("banned"));
		if (Preferences().shadowBan.empty()) {
			box->addRow(object_ptr<Ui::FlatLabel>(box, Phrase("none"), st::boxLabel));
		}
		for (const auto id : Preferences().shadowBan) {
			::Settings::AddButtonWithIcon(box->verticalLayout(),
				rpl::single(Text("unban") + u" · "_q + QString::number(id)), st::settingsButton
			)->addClickHandler([=] {
				auto s = Preferences();
				s.shadowBan.erase(id);
				if (Commit(s)) box->closeBox();
			});
		}
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

void RuleActions(Ui::PopupMenu *menu, HistoryItem *item, const QString &action) {
	const auto peer = DialogId(item->history()->peer->id);
	const auto author = DialogId(item->from()->id);
	const auto text = item->originalText().text;
	const auto session = &item->history()->session();
	const auto full = item->fullId();
	if (action == u"details") menu->addAction(Text("details"), crl::guard(session, [=] {
		if (const auto current = session->data().message(full)) {
			ShowDetails(current);
		}
	}), &st::menuIconInfo);
	if (action == u"create") menu->addAction(Text("create"), [=] {
		auto rule = Filter();
		rule.peer = peer;
		EditRule(rule, text.left(256));
	}, &st::menuIconTagFilter);
	if (action == u"ban" && !item->from()->isSelf()) {
		const auto hidden = Preferences().shadowBan.contains(author);
		menu->addAction(Text(hidden ? "unban" : "ban"), [=] {
			auto s = Preferences();
			if (hidden) s.shadowBan.erase(author);
			else s.shadowBan.emplace(author);
			Commit(s);
		}, hidden ? &st::menuIconUserShow : &st::menuIconUserHide);
	}
}

} // namespace Memo
