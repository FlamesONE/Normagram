#pragma once

#include "data/data_channel.h"
#include "data/data_user.h"
#include "data/data_session.h"

namespace Memo {

inline uint64 AuthorHash(PeerData *peer) {
	if (const auto user = peer->asUser()) {
		return user->isInaccessible() ? 0 : user->accessHash();
	}
	const auto channel = peer->asChannel();
	return channel ? channel->accessHash() : 0;
}

inline PeerData *RestoreAuthor(Data::Session &owner, PeerId id, const QString &name, uint64 access) {
	if (!id || (!peerIsUser(id) && !peerIsChannel(id) && !peerIsChat(id))) return nullptr;
	const auto peer = owner.peer(id);
	if (peer->isLoaded() || peer->isSelf()) return peer;
	if (const auto user = peer->asUser()) {
		if (!user->isInaccessible()) {
			if (!user->accessHash() && access) user->setAccessHash(access);
			if (user->name().isEmpty() && !name.isEmpty()) user->setName(name, {}, {}, user->username());
		}
	} else if (const auto channel = peer->asChannel()) {
		if (!channel->accessHash() && access) channel->setAccessHash(access);
		if (channel->name().isEmpty() && !name.isEmpty()) channel->setName(name, channel->username());
	}
	return peer;
}

} // namespace Memo
