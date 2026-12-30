#pragma once

#include "memo/delivery_policy.h"
#include "mtproto/core_types.h"

namespace Api { struct SendOptions; }

namespace Memo {

struct SendDate {
	explicit SendDate(const Api::SendOptions &options);
	operator MTPint() const;
	TimeId date;
	bool automatic;
};

} // namespace Memo
