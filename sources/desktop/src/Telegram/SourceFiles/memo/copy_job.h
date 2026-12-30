#pragma once

#include "memo/notes.h"
#include "styles/style_info.h"
#include "ui/widgets/popup_menu.h"
#include "ui/vertical_list.h"
#include "window/window_controller.h"
#include "core/application.h"
#include "styles/style_layers.h"
#include "styles/style_boxes.h"
#include "boxes/abstract_box.h"
#include "ui/text/text_utilities.h"
#include "ui/toast/toast.h"
#include "ui/layers/generic_box.h"
#include "ui/boxes/confirm_box.h"
#include "ui/widgets/buttons.h"
#include "ui/widgets/labels.h"
#include "ui/widgets/checkbox.h"
#include "data/data_changes.h"
#include "data/data_chat.h"
#include "memo/copies.h"
#include "memo/copy_store.h"
#include "memo/strings.h"
#include "apiwrap.h"
#include "data/data_channel.h"
#include "data/data_histories.h"
#include "window/window_session_controller.h"
#include "styles/style_widgets.h"
#include <QtCore/QStorageInfo>
#include <QtCore/QJsonArray>
#include <QtCore/QPointer>
#include <QtWidgets/QVBoxLayout>

namespace Memo::Copies {
namespace {

Repository Db() {
	return Repository(Database().connection());
}

Id External(PeerId id) {
	const auto bare = Id(id.value & PeerId::kChatTypeMask);
	return peerIsChannel(id) ? -1000000000000LL - bare : peerIsChat(id) ? -bare : bare;
}

PeerId Internal(Id id) {
	return (id < -1000000000000LL) ? peerFromChannel(ChannelId(-1000000000000LL - id))
		: (id < 0) ? peerFromChat(ChatId(-id)) : peerFromUser(UserId(id));
}

QString Folder(const Chat &c) {
	return Directory() + u"chat_copies/%1/%2/"_q.arg(c.account).arg(c.peer);
}

Chat Describe(PeerData *peer) {
	auto c = Chat{ Id(peer->session().uniqueId()), External(peer->id), peer->name().toStdString(),
		QDateTime::currentSecsSinceEpoch(), "running", peer->allowsForwarding() ? "all" : "text",
		!peer->allowsForwarding() };
	for (const auto &old : Db().list(c.account)) {
		if (old.peer == c.peer && old.cursor && (old.state == "paused" || old.state == "running")) {
			c.stamp = old.stamp;
			c.cursor = old.cursor;
			c.mode = c.restricted ? "text" : old.mode;
		} else if (old.peer == c.peer) {
			c.stamp = std::max(c.stamp, old.stamp + 1);
		}
		if (old.peer == c.peer && old.restricted) {
			c.restricted = true;
			c.mode = "text";
		}
	}
	return c;
}

constexpr auto EntityNames = std::array{
	"invalid", "url", "text_link", "email", "hashtag", "cashtag", "mention",
	"text_mention", "custom_emoji", "bot_command", "media_timestamp", "colorized",
	"phone_number", "bank_card", "ton_address", "bold", "semibold", "italic",
	"underline", "strikethrough", "code", "pre", "blockquote", "spoiler",
	"subscript", "superscript", "marked", "formatted_date" };

QJsonObject Portable(QJsonObject data, bool restricted) {
	auto clean = QJsonObject();
	for (const auto key : { "text", "name", "forwardDate", "forwardName", "edited",
			"service", "reactions", "preview", "quote", "replyName", "out", "kind" }) {
		clean.insert(QLatin1String(key), data.value(QLatin1String(key)));
	}
	if (!restricted) {
		for (const auto key : { "filename", "mime", "bytes", "voice", "photo", "video", "round", "sticker", "mediaId" }) {
			clean.insert(QLatin1String(key), data.value(QLatin1String(key)));
		}
		clean.insert(u"media"_q, data.value(u"kind"_q));
	}
	const auto author = PeerId(data.value(u"author"_q).toString().toULongLong());
	clean.insert(u"author"_q, QString::number(External(author)));
	clean.insert(u"group"_q, data.value(u"album"_q));
	for (const auto key : { "reply", "topic" }) {
		clean.insert(QLatin1String(key), QString::number(data.value(QLatin1String(key)).toInt()));
	}
	auto entities = QJsonArray();
	for (const auto entry : data.value(u"entities"_q).toArray()) {
		const auto a = entry.toArray();
		if (a.size() != 4) continue;
		const auto type = a[0].toInt();
		if (type <= 0 || type >= int(EntityNames.size())) continue;
		auto value = a[3].toString();
		if (type == int(EntityType::MentionName)) value = value.section('.', 0, 0);
		entities.append(QJsonObject{
			{ u"type"_q, QString::fromLatin1(EntityNames[type]) }, { u"offset"_q, a[1] },
			{ u"length"_q, a[2] }, { u"data"_q, value } });
	}
	clean.insert(u"entities"_q, entities);
	if (!restricted && !data.value(u"timed"_q).toBool() && !data.contains(u"expiredAt"_q)) {
		for (const auto key : { "authorAccessHash", "cacheHigh", "cacheLow", "buttons",
				"stickerSetHash", "editFile", "thumbnail" }) data.remove(QLatin1String(key));
		clean.insert(u"native"_q, data);
		clean.insert(u"native_layer"_q, 1);
	}
	return clean;
}

Record Pack(const Chat &c, Id mid, Id stamp, QJsonObject data, Fn<void(QString, QString)> saveEdit = nullptr) {
	const auto local = Key{ c.account, Id(Internal(c.peer).value), mid };
	const auto prior = Decode({ local, 0, Db().previous(c, mid) });
	const auto note = LocalNote(local);
	if (!note.isEmpty()) data.insert(u"note"_q, note);
	const auto file = prior.value(u"file"_q).toString();
	if (!c.restricted && !data.contains(u"file"_q) && data.contains(u"mediaId"_q)
		&& data.value(u"mediaId"_q) == prior.value(u"mediaId"_q)
		&& !file.isEmpty() && !file.contains('/') && !file.startsWith('.')
		&& QFileInfo(Folder(c) + file).isFile()) {
		data.insert(u"file"_q, file);
	}
	auto edits = prior.value(u"versions"_q).toArray();
	for (const auto &r : Database().versions(local)) {
		const auto snapshot = Decode(r);
		auto old = Portable(snapshot, c.restricted || snapshot.value(u"timed"_q).toBool());
		old.remove(u"native"_q);
		old.remove(u"native_layer"_q);
		const auto token = snapshot.value(u"editFile"_q).toString();
		const auto source = EditPath(local, token);
		if (!c.restricted && saveEdit && !token.isEmpty() && QFileInfo(source).isFile()
			&& (c.mode == "all" || (c.mode == "light" && (old.value(u"photo"_q).toBool()
				|| old.value(u"voice"_q).toBool() || old.value(u"sticker"_q).toBool())))) {
			const auto file = QString::number(mid) + '-' + QUuid(token).toString(QUuid::WithoutBraces) + u".bin"_q;
			saveEdit(Folder(c) + file, source);
			old.insert(u"file"_q, file);
		}
		if (!old.contains(u"edited"_q)) old.insert(u"edited"_q, qint64(r.date));
		if (!edits.contains(old)) edits.append(old);
	}
	data.insert(u"versions"_q, edits);
	return { { c.account, c.peer, mid }, stamp, QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString() };
}

QString Size(qint64 bytes) {
	auto value = double(bytes);
	for (const auto unit : { "unit_bytes", "unit_kb", "unit_mb", "unit_gb" }) {
		if (value < 1024 || std::string_view(unit) == "unit_gb") {
			return QLocale().toString(value, 'f', value < 10 && bytes >= 1024 ? 1 : 0)
				+ QChar(0xA0) + Text(unit);
		}
		value /= 1024;
	}
	return {};
}

class Job;
std::map<PeerData*, Job*> Jobs;
void ReadChat(Window::SessionController *controller, Chat c);

class Job final : public QObject {
public:
	Job(PeerData *peer, Chat c, Fn<void()> action, bool resume,
			bool prerequisite = false, bool revoke = false, bool clear = false)
	: _peer(peer)
	, _remove(bool(action) && !prerequisite)
	, _retry(action)
	, _transfer(Db(), std::move(c), std::move(action))
	, _resume(resume)
	, _warning(!_remove ? QString() : Text(clear
		? (revoke ? "cc_clear_both" : "cc_clear")
		: (revoke ? "cc_both" : "cc_delete"))) {
		_revoke = revoke;
		_clear = clear;
		Jobs.emplace(peer, this);
		peer->session().lifetime().add([weak = QPointer(this)] { if (weak) delete weak.data(); });
		_group = std::make_shared<Ui::RadiobuttonGroup>(info().mode == "text" ? 2 : info().mode == "light" ? 1 : 0);
		_status = Text("cc_loading");
		if (!_resume) show();
		request(true);
	}
	~Job() {
		cancelDownloads();
		if (_box) {
			const auto box = _box;
			_box = nullptr;
			box->closeBox();
		}
		if (Jobs.contains(_peer) && Jobs.at(_peer) == this) Jobs.erase(_peer);
	}
	void beforeRemoval(HistoryItem *item) {
		if (!_started || _finished || !item->isRegular()) return;
		const auto id = item->id.bare;
		if (_transfer.received.contains(id)) return deleted(id);
		if (!_deleted.insert(id).second) return;
		const auto snapshot = Snapshot(item);
		if (snapshot.value(u"timed"_q).toBool()) return;
		auto data = Portable(snapshot, info().restricted || item->forbidsSaving());
		data.insert(u"deleted"_q, true);
		const auto key = Identity(item->history(), item->id);
		if (!write(id, item->date(), data, nullptr, MediaPath(key))) return fail();
		++_revision;
	}
	void deleted(Id id) {
		if (!_started || _finished) return;
		_deleted.insert(id);
		if (!_transfer.received.contains(id)) return;
		const auto raw = Db().previous(info(), id);
		auto data = Decode({ {}, 0, raw });
		data.insert(u"deleted"_q, true);
		Query q(Database().connection(), "SELECT stamp FROM chat_copy_items WHERE account=? AND peer=? AND mid=?", info());
		q.bind(id);
		if (raw.empty() || !q.next() || !_transfer.append({
				{ info().account, info().peer, id }, q.number(0),
				QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString() }, false)) return fail();
		++_revision;
	}
	void show() {
		if (_box || _disposed) return;
		const auto weak = QPointer(this);
		Ui::show(Box([=](not_null<Ui::GenericBox*> box) {
			if (!weak || _disposed) return;
			_box = box.get();
			box->setObjectName(u"copy-prompt"_q);
			box->setTitle(rpl::single(_peer->name()));
			_label = box->addRow(object_ptr<Ui::FlatLabel>(box, _status, st::boxLabel));
			if (!_started && !_finished) {
				auto i = 0;
				for (const auto name : { "cc_all", "cc_light", "cc_text" }) {
					const auto radio = box->addRow(object_ptr<Ui::Radiobutton>(
						box, _group, i++, Text(name), st::defaultBoxCheckbox),
						style::margins(st::boxPadding.left(), 5, st::boxPadding.right(), 5));
					_radios.push_back(radio);
					radio->setDisabled(info().restricted || info().cursor != 0);
				}
			}
			_hint = box->addRow(object_ptr<Ui::FlatLabel>(box, hint(), st::boxLabel));
			if (!_warning.isEmpty()) box->addRow(object_ptr<Ui::FlatLabel>(box, _warning, st::boxLabel));
			box->boxClosing() | rpl::on_next([=] {
				if (!weak || _box != box.get()) return;
				_box = nullptr;
				_label = _hint = nullptr;
				if (!_started || _finished) dispose();
			}, box->lifetime());
			buttons();
		}));
	}
private:
	Chat &info() { return _transfer.info; }
	QString hint() {
		return _space ? Text("cc_space") : info().restricted ? Text("cc_restricted")
			: _bytes ? Text("cc_file").arg(Size(_bytes)) : Text("cc_hint");
	}
	void status(QString text) {
		_status = text;
		if (_label) _label->setText(text);
		if (_hint) _hint->setText(hint());
	}
	void buttons() {
		if (!_box) return;
		const auto box = _box;
		const auto weak = QPointer(this);
		box->clearButtons();
		const auto close = [=] { if (box) box->closeBox(); };
		if (_finished) {
			if (_busy) {
				box->addButton(Phrase("arc_retry"), [=] {
					if (!weak) return;
					const auto peer = _peer;
					const auto next = Describe(peer);
					const auto retry = _retry;
					const auto saveOnly = !_remove;
					const auto revoke = _revoke;
					const auto clear = _clear;
					close();
					new Job(peer, next, retry, false, saveOnly, revoke, clear);
				});
				box->addButton(Phrase("cc_keep"), close);
				return;
			}
			if (_space) box->addButton(Phrase("cc_text"), [=] {
				if (!weak) return;
				const auto p = _peer;
				close();
				auto next = Describe(p);
				next.mode = "text";
				new Job(p, next, nullptr, false);
			});
			box->addButton(Phrase("info_close"), close);
		} else if (_choice) {
			if (_remove) box->addButton(Phrase("cc_anyway"), [=] {
				if (!weak || !_choice) return;
				_choice = false;
				buttons();
				request(false, true, true);
			}, st::attentionBoxButton);
			box->addButton(Phrase("cc_keep"), [=] {
				if (!weak) return;
				_finished = true;
				close();
			});
			box->addLeftButton(Phrase("arc_retry"), [=] {
				if (!weak || !_choice) return;
				_choice = false;
				_transfer.received.clear();
				_started = false;
				_bytes = 0;
				info().cursor = _offset = _floor = _top = 0;
				_round = 0;
				info().state = "running";
				start();
			});
		} else if (_started) {
			box->addButton(Phrase("cc_hide"), close);
			box->addLeftButton(Phrase("cc_stop"), [=] {
				if (!weak) return;
				_transfer.stop();
				_finished = true;
				close();
			}, st::attentionBoxButton);
		} else {
			if (_ready) box->addButton(Phrase(_remove ? "cc_confirm" : info().cursor ? "cc_continue" : "cc_save"),
				[=] { if (weak) start(); });
			box->addButton(Phrase("cancel"), close);
		}
	}
	void cancelDownloads() {
		for (const auto &file : _files) Pending().erase(file.path);
		_files.clear();
	}
	void dispose() {
		if (_disposed) return;
		_disposed = _finished = true;
		cancelDownloads();
		Jobs.erase(_peer);
		deleteLater();
	}
	void fail(const char *key = "cc_failed") {
		cancelDownloads();
		if (_started) _transfer.stop();
		_finished = true;
		_busy = std::string_view(key) == "cc_busy";
		status(Text(key));
		if (!_box) show();
		else buttons();
	}
	void request(bool initial, bool final = false, bool allowMissing = false) {
		const auto weak = QPointer(this);
		const auto probe = _probe && !initial && !final;
		_peer->session().api().request(MTPmessages_GetHistory(
			_peer->input(), MTP_int(initial || final || probe ? 0 : int(_offset)),
			MTP_int(0), MTP_int(0), MTP_int(initial || final ? 1 : 100),
			MTP_int(probe ? int(_offset) : 0), MTP_int(0), MTP_long(0)
		)).done([=](const MTPmessages_Messages &result) {
			if (!weak || _finished) return;
			const auto count = result.match(
				[](const MTPDmessages_messagesNotModified &) { return -1; },
				[](const MTPDmessages_messages &d) { return int(d.vmessages().v.size()); },
				[](const auto &d) { return d.vcount().v; });
			if (count < 0) return fail();
			result.match([&](const MTPDmessages_messagesNotModified &) { fail(); }, [&](const auto &d) {
				const auto &messages = d.vmessages().v;
				const auto latest = messages.empty() ? 0 : IdFromMessage(messages.front()).bare;
				auto &owner = _peer->owner();
				owner.processUsers(d.vusers());
				owner.processChats(d.vchats());
				_peer->processTopics(d.vtopics());
				if (!_peer->allowsForwarding() && !info().restricted) {
					if (!initial) return fail();
					info().restricted = true;
					info().mode = "text";
					_group->setValue(2);
					for (const auto &radio : _radios) if (radio) radio->setDisabled(true);
				}
				if (initial || final) {
					info().expected = count;
					if constexpr (requires { d.is_inexact(); }) _inexact = d.is_inexact();
				}
				if (initial) {
					_ready = true;
					_initialTop = latest;
					status(Text("cc_info").arg(count).arg(Size(freeBytes())));
					buttons();
					if (_resume) start();
				} else if (final) {
					if (latest > _top) {
						if (++_round > 5) return fail("cc_busy");
						_floor = _top;
						_top = latest;
						_offset = 0;
						_probe = _end = false;
						return request(false);
					}
					if (!latest && count > 0 && !_top) return fail();
					if (latest < _top) {
						for (auto i = _transfer.received.upper_bound(latest); i != _transfer.received.end();) {
							const auto id = *i++;
							deleted(id);
							if (_finished) return;
						}
						_top = latest;
					}
					verify(allowMissing);
				} else {
					if (messages.empty()) {
						if (!probe && _offset > 1) {
							_probe = true;
							return request(false);
						}
						if (!_offset && (_initialTop || count)) return fail();
						_probe = false;
						return request(false, true);
					}
					_probe = false;
					if (!_offset) _top = std::max(_top, Id(latest));
					for (const auto &m : messages) {
						const auto id = IdFromMessage(m).bare;
						if (id <= _floor) {
							_end = true;
							break;
						}
						if (PeerFromMessage(m) != _peer->id || !DateFromMessage(m)
							|| (_offset && id >= _offset)) return fail();
						const auto item = owner.addNewMessage(m, MessageFlags(), NewMessageType::Existing);
						if (!item || !IsServerMsgId(item->id)) return fail();
						_offset = item->id.bare;
						_page.push_back(item->fullId());
						if (_offset == 1) _end = true;
					}
					advance();
				}
			});
		}).fail([=] { if (weak && !_finished) fail(); }).send();
	}
	qint64 freeBytes() { return QStorageInfo(Directory()).bytesAvailable(); }
	void start() {
		if (_started || _finished) return;
		if (!_resume && !info().cursor) info().mode = info().restricted || _group->current() == 2
			? "text" : _group->current() == 1 ? "light" : "all";
		if (freeBytes() < 1024 * 1024 || !_transfer.start(false)) return fail();
		_started = true;
		if (_box) {
			for (const auto &button : _radios) if (button) button->setDisabled(true);
			buttons();
		}
		_offset = info().cursor;
		_probe = _end = false;
		if (_offset) {
			_restored = 0;
			return restore();
		}
		local();
	}
	void restore() {
		if (_finished) return;
		auto more = false;
		if (!Db().batch(info(), _restored, [&](const Record &r) {
			const auto data = Decode(r);
			if (data.isEmpty()) return false;
			const auto scan = data.value(u"scan"_q).toString().toLongLong();
			const auto live = (!scan || scan == info().stamp) && r.key.message >= info().cursor
				&& !data.value(u"deleted"_q).toBool();
			_transfer.track(r, live);
			if (live && !data.value(u"extension"_q).toBool()) _top = std::max(_top, r.key.message);
			return true;
		}, more)) return fail();
		if (more) QTimer::singleShot(0, this, [=] { restore(); });
		else local();
	}
	void local() {
		if (!QDir().mkpath(Folder(info()))) return fail();
		const auto history = _peer->owner().history(_peer);
		for (const auto &row : Database().page(Identity(history, 1), ServerMaxMsgId.bare)) {
			const auto data = Decode(row);
			if (data.isEmpty()) return fail();
			if (data.value(u"timed"_q).toBool()) continue;
			auto clean = Portable(data, info().restricted);
			clean.insert(u"deleted"_q, true);
			if (!write(row.key.message, row.date, clean, nullptr, MediaPath(row.key))) return fail();
		}
		advance();
	}
	bool write(Id mid, Id date, QJsonObject data, HistoryItem *item, QString source) {
		const auto hasFile = data.contains(u"mediaId"_q) && (info().mode == "all"
			|| (info().mode == "light" && (data.value(u"photo"_q).toBool()
				|| data.value(u"voice"_q).toBool() || data.value(u"sticker"_q).toBool())));
		if (hasFile) {
			_bytes += data.value(u"bytes"_q).toString().toLongLong();
			if (_hint) _hint->setText(hint());
			const auto size = data.value(u"bytes"_q).toString().toLongLong();
			const auto name = QString::number(mid) + '-' + QString::number(data.value(u"mediaId"_q).toString().toULongLong()) + u".bin"_q;
			const auto path = Folder(info()) + name;
			if (!QFileInfo::exists(path)) {
				if (size > freeBytes() - 1024 * 1024) {
					_space = true;
					return false;
				}
				CopyFailures().erase(path);
				if (item) PreserveAt(item, path, true);
				else Copy(path, source);
				_files.push_back({ path, item ? item->fullId() : FullMsgId(), source });
			}
			data.insert(u"file"_q, name);
		}
		if (_round) data.insert(u"extension"_q, true);
		if (item) data.insert(u"scan"_q, QString::number(info().stamp));
		return _transfer.append(Pack(info(), mid, date, data, [=](QString path, QString source) {
			if (!QFileInfo::exists(path)) {
				Copy(path, source);
				_files.push_back({ path, {}, source });
			}
		}), item != nullptr);
	}
	void advance() {
		if (_finished) return;
		status(Text("cc_progress").arg(_transfer.received.size()).arg(info().expected));
		while (!_page.empty() && _files.size() < 4) {
			const auto id = _page.back();
			const auto item = _peer->owner().message(id);
			_page.pop_back();
			if (_deleted.contains(id.msg.bare)) continue;
			if (!item) return fail();
			const auto data = Snapshot(item);
			auto clean = Portable(data, info().restricted || item->forbidsSaving() || data.value(u"timed"_q).toBool());
			clean.insert(u"pinned"_q, item->isPinned());
			if (!write(item->id.bare, item->date(), clean, item, {})) return fail();
		}
		if (!_files.empty()) {
			for (auto i = _files.begin(); i != _files.end();) {
				if (CopyFailures().erase(i->path)) return fail();
				if (QFileInfo::exists(i->path)) {
					i = _files.erase(i);
				} else if (Pending().contains(i->path) || ++i->ticks < 16) {
					++i;
				} else if (!i->retried) {
					i->retried = true;
					i->ticks = 0;
					if (const auto item = _peer->owner().message(i->id)) PreserveAt(item, i->path, true);
					else Copy(i->path, i->source);
					++i;
				} else {
					i = _files.erase(i);
				}
			}
			QTimer::singleShot(250, this, [=] { advance(); });
			return;
		}
		if (!_floor && !_round && _offset) info().cursor = _offset;
		if (!Db().save(info())) return fail();
		if (_end || _offset == 1) request(false, true);
		else request(false);
	}
	void verify(bool approved) {
		_transfer.beginCheck();
		_checkRevision = _revision;
		status(Text("cc_verify"));
		check(approved);
	}
	void check(bool approved) {
		if (_finished) return;
		if (_checkRevision != _revision) {
			if (!_files.empty()) return advance();
			return request(false, true);
		}
		auto more = false;
		const auto file = [&](const QJsonObject &data) {
			const auto name = data.value(u"file"_q).toString();
			if (name.isEmpty()) return true;
			if (name.contains('/') || name.startsWith('.')) return false;
			auto f = QFile(Folder(info()) + name);
			const auto bytes = data.value(u"bytes"_q).toString().toLongLong();
			if (QFileInfo(f).isSymLink() || !f.open(QIODevice::ReadOnly) || f.read(1).isEmpty()
				|| (!data.value(u"photo"_q).toBool() && bytes > 0 && f.size() != bytes)) ++_transfer.missing;
			return true;
		};
		if (!_transfer.checkBatch([&](const Record &r) {
			const auto data = Decode(r);
			if (data.isEmpty() || !file(data)) return false;
			for (const auto edit : data.value(u"versions"_q).toArray()) if (!file(edit.toObject())) return false;
			return true;
		}, more)) return fail();
		if (more) {
			QTimer::singleShot(0, this, [=] { check(approved); });
			return;
		}
		if (freeBytes() < 1024 * 1024) return fail();
		const auto mismatch = _inexact || Id(_transfer.received.size()) != info().expected;
		auto message = mismatch
			? Text("cc_mismatch").arg(_transfer.received.size()).arg(info().expected) : QString();
		if (_transfer.missing) message += (message.isEmpty() ? QString() : u"\n"_q)
			+ Text("cc_missing").arg(_transfer.missing);
		if (!_peer->allowsForwarding() && !info().restricted) return fail();
		if (_transfer.finish(mismatch, approved)) {
			const auto c = info();
			const auto app = Core::App().activeWindow();
			const auto controller = app ? app->sessionController() : nullptr;
			_finished = true;
			if (_box) _box->closeBox();
			dispose();
			if (controller && &controller->session() == &_peer->session()) {
				auto text = TextWithEntities{ Text("cc_saved") + ' ' };
				text.append(Ui::Text::Link(Text("cc_open")));
				if (!message.isEmpty()) text.append('\n' + message);
				controller->showToast({
					.text = std::move(text),
					.filter = [=, guard = base::make_weak(controller)](const ClickHandlerPtr &, Qt::MouseButton) {
						if (guard) ReadChat(guard.get(), c);
						return true;
					},
				});
			}
		} else if (info().state == "missing" || info().state == "partial") {
			_choice = true;
			status(message);
			if (!_box) show();
			else buttons();
		} else fail();
	}
	struct File {
		QString path;
		FullMsgId id;
		QString source;
		int ticks = 0;
		bool retried = false;
	};
	PeerData *_peer;
	bool _remove;
	Fn<void()> _retry;
	Transfer _transfer;
	bool _busy = false, _revoke = false, _clear = false;
	bool _resume;
	bool _started = false;
	bool _finished = false;
	Id _top = 0;
	qint64 _bytes = 0;
	QString _warning, _status;
	QPointer<Ui::GenericBox> _box;
	Ui::FlatLabel *_label = nullptr;
	Ui::FlatLabel *_hint = nullptr;
	std::shared_ptr<Ui::RadiobuttonGroup> _group;
	std::vector<QPointer<Ui::Radiobutton>> _radios;
	std::set<Id> _deleted;
	Id _offset = 0, _floor = 0, _initialTop = 0, _restored = 0;
	int _round = 0, _revision = 0, _checkRevision = 0;
	bool _probe = false, _end = false, _inexact = false;
	bool _ready = false, _disposed = false, _space = false, _choice = false;
	std::vector<FullMsgId> _page;
	std::vector<File> _files;
};

} // namespace

QString Label() { return Text("cc_save") + '\n' + Text("cc_hint"); }
bool Default() { return Option("save_chat_on_delete") == u"always"_q; }

void BeforeRemoval(HistoryItem *item) {
	if (const auto i = Jobs.find(item->history()->peer); i != Jobs.end()) i->second->beforeRemoval(item);
}

void Deleted(Main::Session *session, PeerId peer, const QVector<MTPint> &ids) {
	for (const auto &[p, job] : Jobs) {
		if (&p->session() != session || (peer ? p->id != peer : p->isChannel())) continue;
		for (const auto &id : ids) job->deleted(id.v);
	}
}

void Begin(PeerData *peer, Fn<void()> remove, bool revoke, bool clear) {
	if (!peer || (!peerIsUser(peer->id) && !peerIsChat(peer->id) && !peerIsChannel(peer->id))) return;
	if (Jobs.contains(peer)) return Jobs.at(peer)->show();
	if (const auto previous = peer->migrateFrom()) {
		if (Jobs.contains(previous)) return Jobs.at(previous)->show();
		new Job(previous, Describe(previous), crl::guard(&peer->session(), [=] {
			if (!Jobs.contains(peer)) new Job(peer, Describe(peer), remove, false, false, revoke, clear);
		}), false, true);
	} else {
		new Job(peer, Describe(peer), std::move(remove), false, false, revoke, clear);
	}
}

void Resume(Main::Session *session) {
	QTimer::singleShot(3000, crl::guard(session, [=] {
		const auto pending = std::make_shared<std::set<Id>>();
		for (const auto &c : Db().list(session->uniqueId())) {
			if (c.state != "running") continue;
			if (const auto p = session->data().peerLoaded(Internal(c.peer)); p && !Jobs.contains(p)) {
				auto next = Describe(p);
				if (!next.restricted) next.mode = c.mode;
				new Job(p, next, nullptr, true);
			} else if (!p) {
				pending->insert(c.peer);
			}
		}
		if (pending->empty()) return;
		session->changes().peerUpdates(
			Data::PeerUpdate::Flag::FullInfo | Data::PeerUpdate::Flag::Name
		) | rpl::on_next([=](const Data::PeerUpdate &update) {
			const auto peer = update.peer.get();
			const auto id = External(peer->id);
			if (!peer->isLoaded() || !pending->erase(id) || Jobs.contains(peer)) return;
			for (const auto &c : Db().list(session->uniqueId())) {
				if (c.peer != id || c.state != "running") continue;
				auto next = Describe(peer);
				if (!next.restricted) next.mode = c.mode;
				new Job(peer, next, nullptr, true);
				break;
			}
		}, session->lifetime());
	}));
}

void Partial(History *history, int through) {
	if (!history || !history->peer->isUser() || through <= 0 || !Preferences().saveDeleted
		|| ChatFlag(history->peer, "disabled") || Jobs.contains(history->peer)) return;
	auto c = Describe(history->peer);
	for (const auto &old : Db().list(c.account)) if (old.peer == c.peer) return;
	c.state = "partial";
	c.mode = "text";
	const auto rows = Database().cached(Identity(history, 1), through);
	if (rows.empty() || !Db().save(c)) return;
	for (const auto &r : rows) {
		const auto data = Decode(r);
		if (data.isEmpty() || data.value(u"timed"_q).toBool()) continue;
		if (!Db().put(Pack(c, r.key.message, r.date, Portable(data, c.restricted)))) break;
	}
}

} // namespace Memo::Copies
