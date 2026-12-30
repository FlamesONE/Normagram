#pragma once

#include "memo/backup.h"
#include "memo/notes.h"
#include "memo/strings.h"
#include "memo/archive.h"
#include <openssl/evp.h>
#include <openssl/rand.h>
#include <openssl/crypto.h>
#include <QtCore/QSettings>
#include <QtCore/QTemporaryDir>
#include <QtCore/QStandardPaths>
#include <QtWidgets/QInputDialog>

namespace Memo::Vault {
using Controller = Window::SessionController;

inline bool Transform(QString in, QString out, QByteArray password, bool writing) {
	auto input = QFile(in);
	auto output = QSaveFile(out);
	if (!input.open(QIODevice::ReadOnly) || !output.open(QIODevice::WriteOnly)) return false;
	output.setPermissions(QFileDevice::ReadOwner | QFileDevice::WriteOwner);
	auto header = QByteArray("NGRAM01", 7);
	if (password.isEmpty()) {
		if (!writing && input.peek(7) == header) return false;
		while (!input.atEnd()) {
			const auto bytes = input.read(1024 * 1024);
			if (bytes.isEmpty() || output.write(bytes) != bytes.size()) return false;
		}
		return input.error() == QFile::NoError && output.commit();
	}
	auto salt = std::array<unsigned char, 28>();
	auto key = std::array<unsigned char, 32>();
	auto tag = std::array<unsigned char, 16>();
	const auto context = EVP_CIPHER_CTX_new();
	if (!context) return false;
	const auto release = gsl::finally([&] {
		EVP_CIPHER_CTX_free(context);
		OPENSSL_cleanse(key.data(), key.size());
		password.fill(0);
	});
	auto raw = reinterpret_cast<char*>(salt.data());
	if (writing) {
		if (RAND_bytes(salt.data(), salt.size()) != 1 || output.write(header) != 7
			|| output.write(raw, 28) != 28) return false;
	} else if (input.read(7) != header || input.read(raw, 28) != 28 || input.bytesAvailable() < 16) return false;
	if (PKCS5_PBKDF2_HMAC(password.constData(), password.size(), salt.data(), 16,
			600000, EVP_sha256(), 32, key.data()) != 1
		|| EVP_CipherInit_ex(context, EVP_aes_256_gcm(), nullptr, key.data(), salt.data() + 16, writing) != 1) return false;
	auto left = input.bytesAvailable() - (writing ? 0 : 16);
	auto buffer = std::vector<unsigned char>(1024 * 1024 + 32);
	auto n = 0;
	while (left > 0) {
		const auto bytes = input.read(std::min<qint64>(left, 1024 * 1024));
		if (bytes.isEmpty() || EVP_CipherUpdate(context, buffer.data(), &n,
			reinterpret_cast<const unsigned char*>(bytes.constData()), bytes.size()) != 1
			|| output.write(reinterpret_cast<char*>(buffer.data()), n) != n) return false;
		left -= bytes.size();
	}
	if (!writing && (input.read(reinterpret_cast<char*>(tag.data()), 16) != 16
		|| EVP_CIPHER_CTX_ctrl(context, EVP_CTRL_GCM_SET_TAG, 16, tag.data()) != 1)) return false;
	if (EVP_CipherFinal_ex(context, buffer.data(), &n) != 1 || n != 0) return false;
	if (writing && (EVP_CIPHER_CTX_ctrl(context, EVP_CTRL_GCM_GET_TAG, 16, tag.data()) != 1
		|| output.write(reinterpret_cast<char*>(tag.data()), 16) != 16)) return false;
	return output.commit();
}

inline QString Folder() {
	return QSettings(Directory() + u"device.ini"_q, QSettings::IniFormat).value(u"weekly"_q).toString();
}

inline QFileInfoList Weekly(QString path) {
	return path.isEmpty() ? QFileInfoList() : QDir(path).entryInfoList(
		{ u"Normagram-weekly-????????-??????.normagram"_q }, QDir::Files | QDir::NoSymLinks, QDir::Name | QDir::Reversed);
}

inline std::set<std::string> Closed(Controller *c) {
	auto result = std::set<std::string>();
	auto sessions = std::map<Id, Main::Session*>();
	for (const auto &[index, account] : c->session().domain().accounts()) {
		if (account->sessionExists()) sessions.emplace(Id(account->session().uniqueId()), &account->session());
	}
	Copies::Query q(Database().connection(), "SELECT account,peer FROM messages UNION SELECT account,peer FROM edits", {});
	while (q.next()) {
		const auto i = sessions.find(q.number(0));
		const auto id = PeerId(uint64(q.number(1)));
		const auto peer = i != sessions.end() ? i->second->data().peerLoaded(id) : nullptr;
		if (peer ? !peer->allowsForwarding() : !peerIsUser(id)) {
			result.insert(std::to_string(q.number(0)) + '_' + std::to_string(q.number(1)));
		}
	}
	return result;
}

inline bool Busy = false;
inline void Save(Controller *c, QString path, QByteArray password, bool automatic) {
	if (Busy || !Database().flush()) return;
	Busy = true;
	const auto weak = base::make_weak(c);
	const auto root = Directory();
	const auto closed = password.isEmpty() ? Closed(c) : std::set<std::string>();
	crl::async([=] {
		auto stage = QTemporaryDir(root + u"save-XXXXXX"_q);
		const auto tmp = stage.filePath(u"backup.db"_q);
		const auto ok = stage.isValid() && Backup::Create(root.toStdString(), tmp.toStdString(), password.isEmpty() ? &closed : nullptr)
			&& Transform(tmp, path, password, true);
		if (automatic && ok) {
			const auto list = Weekly(QFileInfo(path).absolutePath());
			for (auto i = 3; i < list.size(); ++i) {
				auto file = QFile(list[i].absoluteFilePath());
				if (file.open(QIODevice::ReadOnly) && file.peek(16).startsWith("SQLite format 3")
					&& Backup::Connection(file.fileName().toStdString(), SQLITE_OPEN_READONLY).number("PRAGMA application_id") == 1313295665) file.remove();
			}
		}
		crl::on_main([=] {
			Busy = false;
			if (weak && (!automatic || !ok)) weak->showToast(Text(ok ? "done" : "failed"));
		});
	});
}

inline void Tick(Controller *c) {
	const auto folder = Folder();
	if (Busy || folder.isEmpty() || !QDir(folder).exists()) return;
	const auto list = Weekly(folder);
	const auto now = QDateTime::currentDateTime();
	if (!list.empty() && list.front().lastModified().addDays(7) > now) return;
	Save(c, QDir(folder).filePath(u"Normagram-weekly-"_q + now.toString(u"yyyyMMdd-HHmmss"_q) + u".normagram"_q), {}, true);
}

inline void Schedule(Controller *c) {
	const auto last = Weekly(Folder());
	const auto status = last.empty() ? Text("weekly_none") : last.front().lastModified().toString(u"dd.MM.yyyy HH:mm"_q)
		+ u" · "_q + QLocale().formattedDataSize(last.front().size());
	c->show(Box([=](not_null<Ui::GenericBox*> box) {
		box->setTitle(Phrase("weekly"));
		box->addRow(object_ptr<Ui::FlatLabel>(box, Text("weekly_hint") + '\n' + Folder() + '\n' + status, st::boxLabel));
		box->addButton(Phrase("weekly_folder"), [=] {
			const auto folder = QFileDialog::getExistingDirectory(box, Text("weekly_folder"), Folder());
			if (folder.isEmpty()) return;
			QSettings(Directory() + u"device.ini"_q, QSettings::IniFormat).setValue(u"weekly"_q, folder);
			box->closeBox();
			Tick(c);
		});
		if (!Folder().isEmpty()) box->addButton(Phrase("ng_off"), [=] {
			QSettings(Directory() + u"device.ini"_q, QSettings::IniFormat).remove(u"weekly"_q);
			box->closeBox();
		});
		box->addButton(Phrase("cancel"), [=] { box->closeBox(); });
	}));
}

inline void Transfer(Controller *c, bool writing) {
	if (Busy || !Database().flush()) return;
	const auto path = writing ? QFileDialog::getSaveFileName(c->widget(), Text("backup_save"), u"History.normagram"_q, u"Normagram (*.normagram)"_q)
		: QFileDialog::getOpenFileName(c->widget(), Text("backup_load"), {}, u"Normagram (*.normagram)"_q);
	const auto root = Directory();
	if (path.isEmpty() || QFileInfo(path).absoluteFilePath().startsWith(root)) return;
	auto file = QFile(path);
	if (!writing && !file.open(QIODevice::ReadOnly)) return;
	auto ok = true;
	const auto password = (writing || file.peek(7) == "NGRAM01")
		? QInputDialog::getText(c->widget(), Text(writing ? "backup_save" : "backup_load"),
			Text(writing ? "backup_secret" : "backup_password"), QLineEdit::Password, {}, &ok).toUtf8() : QByteArray();
	if (!ok) return;
	if (writing) return Save(c, path, password, false);
	Busy = true;
	const auto weak = base::make_weak(c);
	crl::async([=] {
		auto stage = std::make_shared<QTemporaryDir>(root + u"restore-XXXXXX"_q);
		const auto tmp = stage->filePath(u"backup.db"_q);
		auto summary = Backup::Summary();
		const auto valid = stage->isValid() && Transform(path, tmp, password, false)
			&& Backup::Read(root.toStdString(), tmp.toStdString(), summary);
		crl::on_main([=] {
			Busy = false;
			if (!weak) return;
			if (!valid) return void(weak->showToast(Text("invalid")));
			weak->show(Ui::MakeConfirmBox({
				.text = Text("backup_summary").arg(summary.added).arg(summary.existing).arg(summary.files),
				.confirmed = crl::guard(c, [=] {
					if (Busy || !Database().flush()) return;
					Busy = true;
					const auto before = root + u"before-"_q + QUuid::createUuid().toString(QUuid::WithoutBraces) + u".normagram"_q;
					crl::async([=] {
						auto check = Backup::Summary();
						const auto ok = Backup::Create(root.toStdString(), before.toStdString())
							&& Backup::Read(root.toStdString(), tmp.toStdString(), check, stage->path().toStdString());
						crl::on_main([=] {
							Busy = false;
							if (ok) {
								LockCache.clear();
								ReminderChanges.fire({});
							}
							if (weak) weak->show(Ui::MakeInformBox(ok ? Text("backup_done").arg(before) : Text("failed")));
						});
					});
				}),
				.confirmText = Text("backup_merge"),
			}));
		});
	});
}

inline void Check(Controller *c) {
	const auto root = Directory();
	Database().flush();
	const auto weak = base::make_weak(c);
	crl::async([=] {
		auto db = Backup::Connection((root + u"memo.db"_q).toStdString(), SQLITE_OPEN_READONLY);
		auto valid = db.valid();
		auto missing = 0;
		auto count = 0;
		const auto rows = db.query("SELECT account,peer,mid,payload FROM messages UNION ALL SELECT account,peer,mid,payload FROM edits");
		auto rc = 0;
		while (valid && rows && (rc = sqlite3_step(rows.get())) == SQLITE_ROW) {
			++count;
			const auto q = rows.get();
			const auto data = QJsonDocument::fromJson(QByteArray(
				reinterpret_cast<const char*>(sqlite3_column_blob(q, 3)), sqlite3_column_bytes(q, 3))).object();
			if (!data.contains(u"mediaId"_q)) continue;
			const auto key = Key{ sqlite3_column_int64(q, 0), sqlite3_column_int64(q, 1), sqlite3_column_int64(q, 2) };
			const auto token = data.value(u"editFile"_q).toString();
			const auto path = token.isEmpty() ? MediaPath(key) : EditPath(key, token);
			if (!QFileInfo::exists(path)) ++missing;
		}
		valid = valid && rc == SQLITE_DONE;
		if (!valid) {
			const auto suffix = u".damaged-"_q + QUuid::createUuid().toString(QUuid::WithoutBraces);
			for (const auto ext : { u""_q, u"-wal"_q, u"-shm"_q }) QFile::copy(root + u"memo.db"_q + ext, root + u"memo.db"_q + suffix + ext);
		}
		crl::on_main([=] {
			if (weak) weak->show(Ui::MakeInformBox(valid ? Text("backup_health").arg(count).arg(missing) : Text("backup_bad")));
		});
	});
}
} // namespace Memo::Vault
