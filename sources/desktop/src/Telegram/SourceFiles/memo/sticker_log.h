#pragma once

#include "memo/preferences.h"
#include "data/data_document.h"
#include "main/main_session.h"
#include <QtCore/QDate>
#include <QtCore/QFile>
#include <QtCore/QJsonDocument>
#include <QtCore/QSaveFile>

namespace Memo {

struct StickerLog {
	QString path;
	QList<quint64> pins;
	QMap<quint64, QString> tags;
	QMap<quint64, QMap<int, int>> uses;
	QSet<quint64> local;
	bool writable = true;

	explicit StickerLog(QString file) : path(std::move(file)) {
		auto input = QFile(path);
		if (!input.exists()) return;
		if (!input.open(QIODevice::ReadOnly)) {
			writable = false;
			return;
		}
		const auto doc = QJsonDocument::fromJson(input.readAll());
		if (!doc.isObject()) {
			writable = false;
			return;
		}
		const auto root = doc.object();
		for (const auto &id : root.value(u"pins"_q).toString().split(',')) {
			if (id.toULongLong() && pins.size() < 20 && !pins.contains(id.toULongLong())) pins.push_back(id.toULongLong());
		}
		for (const auto &key : root.keys()) {
			const auto id = key.toULongLong();
			if (!id) continue;
			const auto row = root.value(key).toObject();
			if (row.value(u"local"_q).toBool()) local.insert(id);
			if (row.contains(u"tag"_q)) tags[id] = row.value(u"tag"_q).toString();
			for (const auto &day : row.keys()) {
				if (day.toInt() > today() - 30 && day.toInt() <= today()) uses[id][day.toInt()] = row.value(day).toInt();
			}
		}
	}
	static int today() {
		return int(QDate::currentDate().toJulianDay());
	}
	int count(quint64 id) const {
		auto result = 0;
		const auto i = uses.constFind(id);
		if (i != uses.cend()) {
			for (auto j = i->cbegin(); j != i->cend(); ++j) if (j.key() > today() - 30) result += j.value();
		}
		return result;
	}
	void save() {
		if (!writable) return;
		auto root = QJsonObject();
		auto pinned = QStringList();
		for (const auto id : pins) pinned.push_back(QString::number(id));
		root.insert(u"pins"_q, pinned.join(','));
		auto ids = local;
		for (auto i = tags.cbegin(); i != tags.cend(); ++i) ids.insert(i.key());
		for (auto i = uses.cbegin(); i != uses.cend(); ++i) ids.insert(i.key());
		const auto cutoff = today() - 30;
		for (const auto id : ids) {
			auto row = QJsonObject();
			if (tags.contains(id)) row.insert(u"tag"_q, tags.value(id));
			if (local.contains(id)) row.insert(u"local"_q, true);
			const auto history = uses.value(id);
			for (auto i = history.cbegin(); i != history.cend(); ++i) {
				if (i.key() > cutoff) row.insert(QString::number(i.key()), i.value());
			}
			if (!row.isEmpty()) root.insert(QString::number(id), row);
		}
		auto file = QSaveFile(path);
		const auto bytes = QJsonDocument(root).toJson(QJsonDocument::Compact);
		if (!file.open(QIODevice::WriteOnly) || file.write(bytes) != bytes.size() || !file.commit()) {
			LOG(("Memo: sticker history write failed."));
		}
	}
	void sent(quint64 id) {
		++uses[id][today()];
		save();
	}
	void forget(quint64 id) {
		pins.removeAll(id);
		uses.remove(id);
		save();
	}
	void clear() {
		pins.clear();
		uses.clear();
		save();
	}
};

inline StickerLog &StickerHistory(Main::Session &session) {
	static auto logs = std::map<quint64, StickerLog>();
	const auto account = session.uniqueId();
	if (const auto i = logs.find(account); i != logs.end()) return i->second;
	return logs.try_emplace(account, Directory() + u"stickers-%1.json"_q.arg(account)).first->second;
}

} // namespace Memo
