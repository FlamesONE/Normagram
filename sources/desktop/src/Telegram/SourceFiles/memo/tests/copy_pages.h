};
const auto mode = qEnvironmentVariable("COPY_TEST");
if (!initial && !final && _offset == 3 && mode == u"stop") return;
if (!initial && !final && !_offset && !_round && mode == u"resume") std::_Exit(92);
if (!initial && !final && _offset == 3 && mode == u"hidden" && _box) _box->closeBox();
if (!initial && !final && _offset == 3 && mode == u"deleted") {
	Deleted(&_peer->session(), _peer->id, { MTP_int(3) });
}
const auto count = mode == u"empty" ? 0
	: mode == u"stream" ? 4 + _round + int(final)
	: (mode == u"new" || mode == u"resume") && (final || _round) ? 5
	: mode == u"deleted" && (final || _offset) ? 3 : 4;
const auto top = (mode == u"deleted" && final) ? 4 : (initial || final || !_offset) ? count : int(_offset) - 1;
auto messages = QVector<MTPMessage>();
const auto lines = QStringList{ u"Привет! Как насчёт пятницы?"_q, u"Давай. Встретимся у входа в парк?"_q, u"Да, до вечера!"_q, u"Буду там в 17:30"_q };
for (int i = top; i > std::max(0, top - (initial || final ? 1 : 2)); --i) {
	if (mode == u"hole" && _offset == 3 && !probe && !final) break;
	messages.push_back(MTP_message(MTP_flags(MTPDmessage::Flag::f_from_id | (i % 2 ? MTPDmessage::Flag::f_out : MTPDmessage::Flags())), MTP_int(i),
		peerToMTP(peerFromUser(UserId(i % 2 ? 41001 : 41002))), {}, {}, peerToMTP(_peer->id),
		{}, {}, {}, {}, {}, {}, MTP_int(QDateTime::currentSecsSinceEpoch() - (8 - i) * 60),
		MTP_string(lines[(i-1) % 4]), {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}));
}
if (mode == u"hidden" && !initial && !final) _peer->owner().history(_peer)->addOlderSlice(messages);
reply(MTP_messages_messagesSlice(MTP_flags(mode == u"inexact" ? MTPDmessages_messagesSlice::Flag::f_inexact : MTPDmessages_messagesSlice::Flags()), MTP_int(count + (mode == u"wrong" ? 3 : 0)), {}, {}, {}, MTP_vector<MTPMessage>(messages),
	MTP_vector<MTPForumTopic>(0), MTP_vector<MTPChat>(0), MTP_vector<MTPUser>(0)));
