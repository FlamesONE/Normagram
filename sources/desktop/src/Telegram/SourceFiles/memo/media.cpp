#include "ui/image/image.h"
#include "memo/options.h"
#include "data/data_peer.h"
#include "base/unixtime.h"
#include "memo/timeline.h"
#include "memo/once.h"
#include "QtCore/QJsonDocument"
#include "storage/cache/storage_cache_database.h"
#include "data/data_photo.h"
#include "data/data_session.h"
#include "memo/archive.h"
#include "memo/attachment.h"
#include "memo/media.h"

#include "data/data_document.h"
#include "data/data_document_media.h"
#include "data/data_file_origin.h"
#include "data/data_photo_media.h"
#include "history/history.h"
#include "history/history_item.h"
#include "main/main_session.h"
#include "memo/preferences.h"
#include "storage/file_download_mtproto.h"

#include <QtCore/QDir>
#include <QtCore/QFile>
#include <QtCore/QFileInfo>
#include <QtCore/QSaveFile>
#include <QtCore/QTimer>
#include <QtCore/QUuid>

#ifdef Q_OS_MAC
#include <QtCore/QTemporaryDir>
#include <fcntl.h>
#include <sys/clonefile.h>
#endif

namespace Memo {
namespace {

struct Download final : base::has_weak_ptr {
	~Download();

	std::shared_ptr<Data::PhotoMedia> photo;
	std::unique_ptr<mtpFileLoader> loader;
	QString temporary;
	rpl::lifetime lifetime;

};

using Jobs = std::map<QString, std::unique_ptr<Download>>;

Download::~Download() {
	lifetime.destroy();
	if (loader && !loader->finished()) {
		loader->cancel();
	}
	if (!temporary.isEmpty()) {
		QFile::remove(temporary);
	}
}

crl::queue &Queue() {
	static const auto queue = new crl::queue();
	return *queue;
}

Jobs &Pending() {
	static auto jobs = Jobs();
	return jobs;
}

std::set<QString> &CopyFailures() {
	static auto failures = std::set<QString>();
	return failures;
}

bool Fits(const QString &path, qint64 size, qint64 limit) {
	if (QFile::exists(path) || size <= 0) {
		return false;
	}
	if (!limit) {
		return true;
	}
	const auto dir = QFileInfo(path).dir();
	for (const auto &file : dir.entryInfoList({ u"*.bin"_q }, QDir::Files)) {
		size += file.size();
		if (size > limit) {
			return false;
		}
	}
	return size <= limit;
}

void Save(
		const QString &path,
		QByteArray bytes,
		std::shared_ptr<QFile> source = nullptr,
		QImage image = {},
		Fn<void()> saved = nullptr) {
	const auto independent = path.startsWith(Directory() + u"chat_copies/"_q);
	const auto limit = independent ? 0 : qint64(Preferences().mediaLimitMB) * 1024 * 1024;
	const auto failed = [=] {
		if (independent) crl::on_main([=] { CopyFailures().insert(path); });
	};
	Queue().async([=] {
		const auto complete = [=] {
			crl::on_main([=] { if (saved) saved(); else MediaReady(path); });
		};
#ifdef Q_OS_MAC
		if (source && source->handle() >= 0) {
			const auto size = source->size();
			if (!Fits(path, size, limit)) return;
			const auto stage = QTemporaryDir(QFileInfo(path).absolutePath() + u"/clone-XXXXXX"_q);
			const auto copy = stage.filePath(u"media"_q);
			if (stage.isValid()
				&& !fclonefileat(source->handle(), AT_FDCWD, QFile::encodeName(copy).constData(), CLONE_NOOWNERCOPY)
				&& QFileInfo(copy).size() == size
				&& QFile::setPermissions(copy, QFile::ReadOwner | QFile::WriteOwner)
				&& QFile::rename(copy, path)) {
				return complete();
			}
		}
#endif
		auto file = QSaveFile(path);
		if (!file.open(QIODevice::WriteOnly)) {
			return failed();
		}
		if (source) {
			while (!source->atEnd()) {
				const auto part = source->read(256 * 1024);
				if (part.isEmpty() || file.write(part) != part.size()) {
					return failed();
				}
			}
		} else if (!bytes.isEmpty()) {
			if (file.write(bytes) != bytes.size()) {
				return failed();
			}
		} else if (image.isNull() || !image.save(&file, "JPG")) {
			return failed();
		}
		if (Fits(path, file.pos(), limit)) {
			if (file.commit()) {
				complete();
			} else {
				failed();
				LOG(("Memo: media write failed."));
			}
		}
	});
}

bool Copy(const QString &path, const QString &source) {
	if (source.isEmpty()) {
		return false;
	}
	auto file = std::make_shared<QFile>(source);
	if (!file->open(QIODevice::ReadOnly)) {
		return false;
	}
	Save(path, {}, std::move(file));
	return true;
}

bool Photo(const QString &path, const std::shared_ptr<Data::PhotoMedia> &view) {
	const auto large = Data::PhotoSize::Large;
	if (!view->loaded()) {
		return false;
	}
	const auto bytes = view->imageBytes(large);
	if (!bytes.isEmpty()) {
		Save(path, bytes);
	} else if (const auto image = view->image(large)) {
		Save(path, {}, nullptr, image->original());
	} else {
		return false;
	}
	return true;
}

void Finish(const QString &path, Download *job) {
	crl::on_main(base::make_weak(job), [=] {
		const auto i = Pending().find(path);
		if (i != Pending().end() && i->second.get() == job) {
			Pending().erase(i);
		}
	});
}

Download *Start(Main::Session *session, const QString &path) {
	const auto job = (Pending()[path] = std::make_unique<Download>()).get();
	const auto weak = base::make_weak(job);
	const auto stop = [=] {
		if (!weak) {
			return;
		}
		const auto i = Pending().find(path);
		if (i != Pending().end() && i->second.get() == job) {
			Pending().erase(i);
		}
	};
	session->lifetime().add(stop);
	QTimer::singleShot(120000, stop);
	return job;
}

void Fetch(DocumentData *doc, FullMsgId origin, const QString &path) {
	if (!doc->hasRemoteLocation() || doc->size <= 0) {
		return;
	}
	const auto job = Start(&doc->session(), path);
	const auto memory = doc->size <= Storage::kMaxFileInMemory;
	if (!memory) {
		job->temporary = path + QUuid::createUuid().toString() + u".part"_q;
	}
	job->loader = std::make_unique<mtpFileLoader>(
		&doc->session(),
		doc->videoPreloadLocation(),
		origin,
		UnknownFileLocation,
		job->temporary,
		doc->size,
		doc->size,
		memory ? LoadToCacheAsWell : LoadToFileOnly,
		LoadFromCloudOrLocal,
		true,
		doc->cacheTag());
	job->loader->updates() | rpl::on_next_error_done([] {
	}, [=](FileLoader::Error error) {
		if (error.failureReason == FileLoader::FailureReason::FileWriteFailure
			&& path.startsWith(Directory() + u"chat_copies/"_q)) CopyFailures().insert(path);
		Finish(path, job);
	}, [=] {
		if (memory) {
			Save(path, job->loader->bytes());
		} else {
			Copy(path, job->temporary);
		}
		Finish(path, job);
	}, job->lifetime);
	job->loader->start();
}

} // namespace

QString MediaPath(Key key) {
	return Directory() + u"media/%1_%2_%3.bin"_q
		.arg(key.account).arg(key.peer).arg(key.message);
}

QString EditPath(Key key, const QString &token) {
	const auto uuid = QUuid::fromString(token);
	if (uuid.isNull()) {
		return {};
	}
	return MediaPath(key).chopped(4) + u"_edit_"_q
		+ uuid.toString(QUuid::WithoutBraces) + u".bin"_q;
}

void PreserveEdit(History *history, Key key, const QJsonObject &data) {
	const auto token = data.value(u"editFile"_q).toString();
	const auto path = EditPath(key, token);
	const auto id = data.value(u"mediaId"_q).toString().toULongLong();
	if (path.isEmpty() || !id || !Preferences().saveMedia) {
		return;
	}
	auto &owner = history->owner();
	QDir().mkpath(QFileInfo(path).absolutePath());
	if (data.value(u"photo"_q).toBool()) {
		if (Photo(path, owner.photo(id)->createMediaView())) {
			return;
		}
	} else {
		const auto doc = owner.document(id);
		const auto bytes = doc->createMediaView()->bytes();
		if (!bytes.isEmpty()) {
			Save(path, bytes);
			return;
		} else if (Copy(path, doc->filepath())) {
			return;
		}
	}
	const auto cache = Storage::Cache::Key{
		data.value(u"cacheHigh"_q).toString().toULongLong(),
		data.value(u"cacheLow"_q).toString().toULongLong(),
	};
	if (cache) {
		const auto weak = base::make_weak(&history->session());
		owner.cache().get(cache, [=](QByteArray &&bytes) {
			if (bytes.isEmpty()) return;
			crl::on_main(weak, [=, bytes = std::move(bytes)] {
				for (const auto &row : Database().versions(key)) {
					if (Decode(row).value(u"editFile"_q).toString() == token) {
						Save(path, bytes);
						break;
					}
				}
			});
		});
	}
}

void PreserveMedia(HistoryItem *item, Key key) {
	PreserveAt(item, MediaPath(key), false);
}

void PreserveAt(HistoryItem *item, const QString &path, bool independent) {
	const auto media = item->media();
	if ((!independent && !Preferences().saveMedia) || !media) {
		return;
	}
	if (Pending().contains(path) || QFile::exists(path)) {
		return;
	}
	QDir().mkpath(QFileInfo(path).absolutePath());
	if (const auto doc = media->document()) {
		const auto limit = qint64(Preferences().mediaLimitMB) * 1024 * 1024;
		if (!independent && limit && doc->size > limit) {
			return;
		}
		const auto bytes = doc->createMediaView()->bytes();
		if (!bytes.isEmpty()) {
			Save(path, bytes);
		} else if (!Copy(path, doc->filepath())) {
			Fetch(doc, item->fullId(), path);
		}
	} else if (const auto photo = media->photo()) {
		const auto view = photo->createMediaView();
		if (!Photo(path, view)) {
			auto &session = item->history()->session();
			const auto job = Start(&session, path);
			job->photo = view;
			session.downloaderTaskFinished() | rpl::on_next([=] {
				if (Photo(path, view)) {
					Finish(path, job);
				}
			}, job->lifetime);
			view->wanted(Data::PhotoSize::Large, item->fullId());
		}
	}
}

void AccountMedia(Id account, bool clear, Fn<void(qint64)> done) {
	const auto root = Directory() + u"media/"_q;
	const auto privateRoot = Directory() + u"private/"_q;
	const auto prefix = QString::number(qint64(account)) + u"_"_q;
	if (clear) {
		std::erase_if(Pending(), [&](const auto &job) {
			return job.first.startsWith(root + prefix);
		});
	}
	Queue().async([=] {
		auto bytes = qint64(0);
		auto failed = false;
		for (const auto &folder : { root, privateRoot }) {
			for (const auto &file : QDir(folder).entryInfoList(
					{ prefix + u"*.bin"_q }, QDir::Files | QDir::NoSymLinks)) {
				bytes += file.size();
				if (clear && !QFile::remove(file.filePath())) failed = true;
			}
		}
		crl::on_main([=] { done(failed ? -1 : bytes); });
	});
}

void EraseMedia(Key key, bool edits) {
	const auto path = MediaPath(key);
	Pending().erase(path);
	Queue().async([=] {
		QFile::remove(path);
		if (edits) {
			const auto file = QFileInfo(path);
			const auto filter = file.completeBaseName() + u"_edit_*.bin"_q;
			for (const auto &entry : file.dir().entryInfoList({ filter }, QDir::Files | QDir::NoSymLinks)) {
				QFile::remove(entry.filePath());
			}
		}
	});
}

namespace Once {
namespace {

std::set<const HistoryItem*> Viewed;

QString Folder() {
	static const auto folder = Directory() + u"private/"_q;
	return folder;
}

} // namespace

Store *Records(bool create) {
#ifdef Q_OS_MAC
	static auto db = std::unique_ptr<Store>();
	if (!db) {
		const auto folder = Folder();
		const auto path = folder + u"history.db"_q;
		if (!create && !QFileInfo::exists(path)) return nullptr;
		if (!QDir().mkpath(folder) || !ExcludeFromBackup(folder)) {
			LOG(("Memo: could not exclude local media from backup."));
			return nullptr;
		}
		db = std::make_unique<Store>(path.toStdString(), [](const std::string &error) {
			LOG(("Memo: %1").arg(QString::fromStdString(error)));
		});
	}
	return db->ready() ? db.get() : nullptr;
#else
	return nullptr;
#endif
}

QString Path(Key key) {
	return Folder() + u"%1_%2_%3.bin"_q.arg(key.account).arg(key.peer).arg(key.message);
}

void Opened(HistoryItem *item) {
	if (Enabled("save_view_once") && item && item->media() && item->media()->ttlSeconds()
		&& Live(item) && item->history()->peer->isUser()) {
		Viewed.insert(item);
	}
}

void Detach(const HistoryItem *item) {
	Viewed.erase(item);
}

void Remove(Key key) {
	if (const auto db = Records(); db && db->remove(key)) {
		const auto path = Path(key);
		Queue().async([=] { QFile::remove(path); });
	}
}

void Capture(HistoryItem *item, bool expired) {
	const auto media = item->media();
	if (!media || !media->ttlSeconds() || !Enabled("save_view_once")
		|| (!item->out() && !Viewed.contains(item)) || !Live(item)
		|| !item->history()->peer->isUser() || ChatFlag(item->history()->peer, "disabled")) return;
	const auto key = Identity(item->history(), item->id);
	const auto path = Path(key);
	if (QFileInfo::exists(path)) {
		if (expired) {
			if (const auto db = Records()) {
				for (auto row : db->page(key, key.message)) {
					auto data = Decode(row);
					if (data.value(u"expiredAt"_q).toInteger()) continue;
					data.insert(u"expiredAt"_q, int(base::unixtime::now()));
					row.payload = QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString();
					if (!db->updatePayload(row)) LOG(("Memo: failed to record media expiry."));
				}
			}
		}
		Refresh(item->history(), item->id);
		return;
	}
	if (!Records(true)) return;
	auto data = Snapshot(item);
	data.insert(u"expiredAt"_q, expired ? int(base::unixtime::now()) : 0);
	const auto row = Record{ key, item->date(), QJsonDocument(data).toJson(QJsonDocument::Compact).toStdString() };
	const auto session = base::make_weak(&item->history()->session());
	const auto saved = [=] {
		const auto db = Records();
		if (!db || !db->deleted(row)) {
			QFile::remove(path);
			return;
		}
		if (session) {
			if (const auto history = session->data().historyLoaded(PeerId(uint64(key.peer)))) {
				Refresh(history, MsgId(key.message));
			}
		}
	};
	if (const auto photo = media->photo()) {
		const auto view = photo->createMediaView();
		if (!view->loaded()) return;
		const auto size = Data::PhotoSize::Large;
		const auto bytes = view->imageBytes(size);
		const auto image = view->image(size);
		if (!bytes.isEmpty() || image) Save(path, bytes, nullptr, image ? image->original() : QImage(), saved);
	} else if (const auto doc = media->document(); doc
			&& (doc->isVideoMessage() || doc->isVoiceMessage() || doc->isVideoFile())) {
		const auto bytes = doc->createMediaView()->bytes();
		if (!bytes.isEmpty() && bytes.size() == doc->size) {
			Save(path, bytes, nullptr, {}, saved);
		} else if (const auto source = doc->filepath(); !source.isEmpty()) {
			const auto file = std::make_shared<QFile>(source);
			if (file->open(QIODevice::ReadOnly) && file->size() == doc->size) Save(path, {}, file, {}, saved);
		}
	}
}

} // namespace Once
} // namespace Memo
#include "memo/copy_job.h"
#include "memo/copy_library.h"
