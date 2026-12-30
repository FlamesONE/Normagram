#pragma once

#include "QtCore/QJsonDocument"
#include "memo/preferences.h"
#include "memo/timeline.h"
#include "data/data_session.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_session.h"
#include <sqlite3.h>
#include <QtCore/QJsonObject>

namespace Memo {

inline QString Fold(QString text) {
	return text.toCaseFolded().replace(u'ё', u'е');
}

inline FullMsgId SearchId(const HistoryItem *item) {
	const auto original = Original(item);
	return original ? FullMsgId(item->fullId().peer, original) : item->fullId();
}

inline bool Newer(const HistoryItem *a, const HistoryItem *b) {
	return a->date() != b->date()
		? a->date() > b->date()
		: SearchId(a).msg > SearchId(b).msg;
}

struct Query {
	Id account = 0;
	Id peer = 0;
	Id migrated = 0;
	Id author = 0;
	Id topic = 0;
	QString text;
};

inline MessageIdsList Find(const QString &path, Query query, std::weak_ptr<int> token) {
	auto result = MessageIdsList();
	sqlite3 *db = nullptr;
	const auto close = gsl::finally([&] { if (db) sqlite3_close(db); });
	if (sqlite3_open_v2(path.toUtf8().constData(), &db, SQLITE_OPEN_READONLY, nullptr) != SQLITE_OK) return {};
	sqlite3_busy_timeout(db, 1500);
	sqlite3_stmt *stmt = nullptr;
	const auto finish = gsl::finally([&] { sqlite3_finalize(stmt); });
	const auto sql = query.peer
		? "SELECT peer,mid,payload FROM messages WHERE account=?1 AND peer IN (?2,?3) ORDER BY stamp DESC,mid DESC"
		: "SELECT peer,mid,payload FROM messages WHERE account=?1 AND peer NOT IN (SELECT peer FROM local_chats WHERE account=?1 AND locked=1) ORDER BY stamp DESC,mid DESC";
	if (sqlite3_prepare_v2(db, sql, -1, &stmt, nullptr) != SQLITE_OK) return {};
	sqlite3_bind_int64(stmt, 1, query.account);
	if (query.peer) {
		sqlite3_bind_int64(stmt, 2, query.peer);
		sqlite3_bind_int64(stmt, 3, query.migrated);
	}
	const auto needle = Fold(query.text.trimmed());
	while (!token.expired() && sqlite3_step(stmt) == SQLITE_ROW) {
		const auto data = QJsonDocument::fromJson(QByteArray::fromRawData(
			reinterpret_cast<const char*>(sqlite3_column_blob(stmt, 2)),
			sqlite3_column_bytes(stmt, 2))).object();
		if (data.contains(u"expiredAt"_q)
			|| (query.author && data.value(u"author"_q).toString().toLongLong() != query.author)
			|| (query.topic && data.value(u"topic"_q).toInteger() != query.topic)) continue;
		if (!Fold(data.value(u"text"_q).toString()).contains(needle)
			&& !Fold(data.value(u"filename"_q).toString()).contains(needle)) continue;
		result.emplace_back(PeerId(uint64(sqlite3_column_int64(stmt, 0))), MsgId(sqlite3_column_int64(stmt, 1)));
		if (!query.peer && result.size() == 3) break;
	}
	return result;
}

inline void Search(std::shared_ptr<int> &generation, Query query, Fn<void(MessageIdsList)> done) {
	const auto path = Directory() + u"memo.db"_q;
	generation = std::make_shared<int>();
	const auto token = std::weak_ptr<int>(generation);
	crl::async([=] {
		auto ids = Find(path, query, token);
		crl::on_main([=, ids = std::move(ids)]() mutable {
			if (!token.expired()) done(std::move(ids));
		});
	});
}

} // namespace Memo
