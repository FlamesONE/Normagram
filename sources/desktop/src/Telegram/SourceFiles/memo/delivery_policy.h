#pragma once

#include <optional>
#include <type_traits>

namespace Memo {

struct SendDate;

constexpr int DeliveryTime(int now, int date, bool automatic) {
	return automatic ? now + 30 : date;
}

template <typename Variant>
struct Delivery {
	Variant request;
	std::optional<Variant> immediate;
};

template <typename Result, typename Request, typename Flags, typename ...Args>
Result Prepare(Flags flags, const Args &...args) {
	const auto automatic = [](const auto &arg) {
		if constexpr (std::is_same_v<std::decay_t<decltype(arg)>, SendDate>) {
			return arg.automatic;
		}
		return false;
	};
	auto result = Result{ Request(flags, args...), std::nullopt };
	if ((automatic(args) || ...)) {
		flags.v &= ~Request::Flag::f_schedule_date;
		result.immediate = Request(flags, args...);
	}
	return result;
}

} // namespace Memo
