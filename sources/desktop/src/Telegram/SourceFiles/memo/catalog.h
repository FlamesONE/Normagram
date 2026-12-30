#pragma once

#include "QtCore/QBuffer"
#include "QtGui/QImageReader"
#include "memo/store.h"
#include <sqlite3.h>
#include <QtCore/QDir>
#include <QtCore/QFileInfo>
#include <QtCore/QJsonDocument>
#include <QtCore/QJsonObject>
#include <QtCore/QSaveFile>
#include <atomic>

namespace Memo::Catalog {

struct Entry {
	Key key;
	qint64 sent = 0;
	qint64 removed = 0;
	qint64 edited = 0;
	QString chat, author, authorId, body, filename, revisions, note;
	QImage thumbnail;
	int duration = 0;
	quint64 authorAccess = 0;
	QString path;
	qint64 size = 0;
	qint64 revisionBytes = 0;
	int kind = 0;
	bool discovered = false;
	bool deleted = false;
	bool changed = false;
};

struct Index {
	std::atomic<bool> cancelled = false;
	std::vector<Entry> rows;
	std::atomic<bool> ready = false;
};

inline void Read(const QString &root, Id account, Index &index) {
	sqlite3 *db = nullptr;
	const auto close = gsl::finally([&] { if (db) sqlite3_close(db); });
	if (sqlite3_open_v2((root + u"memo.db"_q).toUtf8().constData(), &db,
			SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) return;
	sqlite3_busy_timeout(db, 1500);
	const auto sql = R"(
		WITH revisions AS (
			SELECT peer,mid,max(stamp) AS last,min(stamp) AS first,max(rowid) AS latest
			FROM edits WHERE account=?1 AND peer NOT IN (SELECT peer FROM local_chats WHERE account=?1 AND locked=1) GROUP BY peer,mid
		)
		SELECT m.peer,m.mid,m.stamp,m.payload,1,r.last FROM messages m
		LEFT JOIN revisions r ON m.peer=r.peer AND m.mid=r.mid WHERE m.account=?1 AND m.peer NOT IN (SELECT peer FROM local_chats WHERE account=?1 AND locked=1)
		UNION ALL
		SELECT r.peer,r.mid,coalesce(c.stamp,r.first),coalesce(c.payload,e.payload),0,r.last
		FROM revisions r JOIN edits e ON e.rowid=r.latest
		LEFT JOIN cache c ON c.account=?1 AND c.peer=r.peer AND c.mid=r.mid
		WHERE NOT EXISTS(SELECT 1 FROM messages m WHERE m.account=?1 AND m.peer=r.peer AND m.mid=r.mid)
	)";
	sqlite3_stmt *stmt = nullptr;
	const auto finish = gsl::finally([&] { sqlite3_finalize(stmt); });
	if (sqlite3_prepare_v2(db, sql, -1, &stmt, nullptr) != SQLITE_OK) return;
	sqlite3_bind_int64(stmt, 1, account);
	auto status = SQLITE_OK;
	while (!index.cancelled && (status = sqlite3_step(stmt)) == SQLITE_ROW) {
		const auto data = QJsonDocument::fromJson(QByteArray::fromRawData(
			reinterpret_cast<const char*>(sqlite3_column_blob(stmt, 3)), sqlite3_column_bytes(stmt, 3))).object();
		Entry row;
		row.key = { account, sqlite3_column_int64(stmt, 0), sqlite3_column_int64(stmt, 1) };
		row.sent = sqlite3_column_int64(stmt, 2);
		row.deleted = sqlite3_column_int(stmt, 4);
		row.changed = sqlite3_column_type(stmt, 5) != SQLITE_NULL;
		row.edited = data.value(u"edited"_q).toInteger(sqlite3_column_int64(stmt, 5));
		row.removed = data.value(u"deletedAt"_q).toInteger();
		row.discovered = data.value(u"deletedHow"_q).toString() == u"found";
		row.authorAccess = data.value(u"authorAccessHash"_q).toString().toULongLong();
		row.authorId = data.value(u"author"_q).toString();
		row.author = data.value(u"name"_q).toString(row.authorId);
		row.chat = data.value(u"chatName"_q).toString();
		row.body = data.value(u"text"_q).toString();
		row.filename = data.value(u"filename"_q).toString();
		const auto mime = data.value(u"mime"_q).toString().toLower();
		const auto sticker = data.value(u"sticker"_q).toBool(
			mime == u"application/x-tgsticker"
			|| (mime == u"image/webp" && row.filename.toLower() == u"sticker.webp")
			|| (mime == u"video/webm" && row.filename.toLower() == u"sticker.webm"));
		row.kind = sticker ? 4
			: data.value(u"photo"_q).toBool() ? 1
			: data.value(u"video"_q).toBool() ? 2
			: data.value(u"voice"_q).toBool() ? 3
			: data.contains(u"bytes"_q) ? 5 : 0;
		if (row.kind) {
			const auto path = root + u"media/%1_%2_%3.bin"_q.arg(account).arg(row.key.peer).arg(row.key.message);
			const auto info = QFileInfo(path);
			if (info.isFile() && !info.isSymLink()) {
				row.path = path;
				row.size = info.size();
			}
		}
		row.duration = int(data.value(u"duration"_q).toInteger() / 1000);
		if (row.kind == 1 || row.kind == 4) {
			auto buffer = QBuffer();
			buffer.setData(QByteArray::fromBase64(data.value(u"thumbnail"_q).toString().toLatin1()));
			buffer.open(QIODevice::ReadOnly);
			auto reader = QImageReader();
			if (buffer.size()) reader.setDevice(&buffer);
			else if (!row.path.isEmpty()) reader.setFileName(row.path);
			if (buffer.size() || !row.path.isEmpty()) {
				auto size = reader.size();
				if (size.isValid() && size.width() <= 8192 && size.height() <= 8192) {
					const auto crop = std::min(size.width(), size.height());
					reader.setClipRect(QRect((size.width() - crop) / 2, (size.height() - crop) / 2, crop, crop));
					reader.setScaledSize(QSize(68, 68));
					row.thumbnail = reader.read();
				}
			}
		}
		index.rows.push_back(std::move(row));
	}
	if (status != SQLITE_DONE || index.cancelled) return;
	sqlite3_finalize(stmt);
	stmt = nullptr;
	if (sqlite3_prepare_v2(db, "SELECT peer,mid,note FROM message_notes WHERE account=? AND note<>''",
			-1, &stmt, nullptr) == SQLITE_OK) {
		sqlite3_bind_int64(stmt, 1, account);
		auto notes = std::map<Key, QString>();
		while (!index.cancelled && sqlite3_step(stmt) == SQLITE_ROW) {
			notes[{ account, sqlite3_column_int64(stmt, 0), sqlite3_column_int64(stmt, 1) }]
				= QString::fromUtf8(reinterpret_cast<const char*>(sqlite3_column_text(stmt, 2)));
		}
		for (auto &row : index.rows) {
			if (const auto i = notes.find(row.key); i != notes.end()) row.note = i->second;
		}
	}
	auto changed = std::map<Key, Entry*>();
	for (auto &row : index.rows) {
		if (row.changed) changed.emplace(row.key, &row);
	}
	sqlite3_finalize(stmt);
	stmt = nullptr;
	if (sqlite3_prepare_v2(db, "SELECT peer,mid,payload FROM edits WHERE account=?1",
			-1, &stmt, nullptr) != SQLITE_OK) return;
	sqlite3_bind_int64(stmt, 1, account);
	while (!index.cancelled && (status = sqlite3_step(stmt)) == SQLITE_ROW) {
		const auto i = changed.find({ account, sqlite3_column_int64(stmt, 0), sqlite3_column_int64(stmt, 1) });
		if (i == changed.end()) continue;
		const auto data = QJsonDocument::fromJson(QByteArray::fromRawData(
			reinterpret_cast<const char*>(sqlite3_column_blob(stmt, 2)), sqlite3_column_bytes(stmt, 2))).object();
		i->second->revisions += '\n' + data.value(u"text"_q).toString() + '\n' + data.value(u"filename"_q).toString();
	}
	if (status != SQLITE_DONE || index.cancelled) return;
	auto edits = std::map<Key, qint64>();
	const auto prefix = QString::number(account) + '_';
	const auto dir = QDir(root + u"media/"_q);
	for (const auto &file : dir.entryInfoList({ prefix + u"*_edit_*.bin"_q }, QDir::Files | QDir::NoSymLinks)) {
		if (index.cancelled) return;
		const auto parts = file.completeBaseName().split('_');
		if (parts.size() == 5 && parts[3] == u"edit") {
			edits[{ account, parts[1].toLongLong(), parts[2].toLongLong() }] += file.size();
		}
	}
	for (auto &row : index.rows) {
		if (const auto i = edits.find(row.key); i != edits.end()) row.revisionBytes = i->second;
	}
	index.ready = true;
}

inline bool Export(const std::vector<Entry> &rows, const QString &path, bool html,
		const std::shared_ptr<std::atomic<bool>> &cancel) {
	auto file = QSaveFile(path);
	if (!file.open(QIODevice::WriteOnly)) return false;
	const auto write = [&](const QByteArray &bytes) { return file.write(bytes) == bytes.size(); };
	if (!write(html ? QByteArray("<!doctype html><meta charset=utf-8><title>Normagram</title>"
			"<style>body{max-width:44em;margin:3em auto;font:16px system-ui}article{padding:1em;border-bottom:1px solid #bbb}p{white-space:pre-wrap}img{max-width:100%}</style>")
			: QByteArray("["))) return false;
	auto first = true;
	for (const auto &row : rows) {
		if (*cancel) return false;
		auto object = QJsonObject{
			{ u"peer"_q, QString::number(row.key.peer) }, { u"id"_q, row.key.message },
			{ u"chat"_q, row.chat }, { u"author"_q, row.author }, { u"authorId"_q, row.authorId },
			{ u"note"_q, row.note }, { u"sent"_q, row.sent }, { u"text"_q, row.body }, { u"filename"_q, row.filename },
		};
		if (row.removed) {
			object.insert(u"deletedAt"_q, row.removed);
			object.insert(u"deletedHow"_q, row.discovered ? u"found"_q : u"live"_q);
		}
		if (row.edited) object.insert(u"edited"_q, row.edited);
		if (html) {
			const auto date = QDateTime::fromSecsSinceEpoch(row.sent).toString(Qt::ISODate);
			if (!write((u"<article><b>"_q + row.author.toHtmlEscaped() + u" · "_q
				+ row.chat.toHtmlEscaped() + u"</b> "_q + date + u"<p>"_q
				+ row.body.toHtmlEscaped() + u"</p><aside>"_q + row.note.toHtmlEscaped() + u"</aside>"_q).toUtf8())) return false;
		} else if (!first && !write(",")) return false;
		first = false;
		auto json = QJsonDocument(object).toJson(QJsonDocument::Compact);
		if (!row.path.isEmpty()) {
			auto source = QFile(row.path);
			if (!source.open(QIODevice::ReadOnly)) return false;
			if (html) {
				if (!write(row.kind == 1 ? "<img src=\"data:image/jpeg;base64,"
					: "<a download=\"attachment.bin\" href=\"data:application/octet-stream;base64,")) return false;
			} else if (!write(json.chopped(1) + ",\"base64\":\"")) return false;
			while (!source.atEnd()) {
				const auto bytes = source.read(3 * 65536);
				if (*cancel || bytes.isEmpty() || !write(bytes.toBase64())) return false;
			}
			if (!html && !write("\"}")) return false;
			if (html && !write(row.kind == 1 ? QByteArray("\">")
				: QByteArray("\">") + row.filename.toHtmlEscaped().toUtf8() + "</a>")) return false;
		} else if (!html && !write(json)) return false;
		if (html && !write("</article>")) return false;
	}
	return !*cancel && (html || write("]")) && file.commit();
}

} // namespace Memo::Catalog
