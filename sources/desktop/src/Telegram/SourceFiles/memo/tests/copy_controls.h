
#include <QtWidgets/QApplication>

namespace Memo::Copies {

void TestControl(PeerData *peer, QString mode) {
	if (!Jobs.contains(peer)) std::_Exit(93);
	const auto job = Jobs.at(peer);
	if (mode == u"start") job->start();
	else if (mode == u"stop") {
		job->_transfer.stop();
		job->_finished = true;
		job->_box->closeBox();
	} else if (mode == u"close") {
		if (job->_box) job->_box->closeBox();
		job->dispose();
	} else if (mode == u"approve") {
		if (!job->_choice) std::_Exit(91);
		job->request(false, true, true);
	}
}

void TestRead(Window::SessionController *c, Chat chat) {
	ReadChat(c, chat);
}

bool TestSection(int step, Fn<void()> capture) {
	for (const auto widget : QApplication::allWidgets()) {
		const auto view = dynamic_cast<Section*>(widget);
		if (!view || !view->isVisible()) continue;
		if (step == 1) {
			if (view->_items.size() != 4) return false;
			for (const auto &[index, id] : view->_items) {
				const auto local = view->_history->owner().message(id);
				if (!IsCopy(local) || local->mainView() || local->isRegular()
					|| local->isHistoryEntry() || local->originalText().text != Decode(view->_archive.rows->at(index)).value(u"text"_q).toString()) return false;
			}
			view->_bar.showSearch();
			view->_search.setQuery(u"17:30"_q);
		} else if (step == 2) {
			if (!view->_matches || view->_matches->size() != 1) return false;
			capture();
			view->_search.setQuery({});
			view->media();
		} else if (step == 3) {
			if (!view->_matches || !view->_matches->empty()) return false;
			capture();
			view->media();
			view->calendar();
		}
		return true;
	}
	return false;
}

bool TestExport(Chat c, QString root) {
	auto rows = std::vector<Record>();
	if (!Db().each(c, [&](const Record &r) { rows.push_back(r); return true; })) return false;
	return Export(c, rows, root + u"/chat.json"_q, false)
		&& Export(c, rows, root + u"/chat.html"_q, true);
}

void TestLarge(Chat c, Fn<void()> done) {
	const auto started = crl::now();
	Load(c, [=](Rows rows, qint64 bytes) {
		if (!rows || rows->size() != 50000 || bytes <= 0) std::_Exit(89);
		fprintf(stderr, "PASS list 50000 rows %lld ms\n", (long long)(crl::now() - started));
		done();
	});
}

} // namespace Memo::Copies
