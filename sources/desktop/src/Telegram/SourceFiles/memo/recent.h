#pragma once

#include <algorithm>
#include <set>
#include <vector>

namespace Memo {

template <typename Pack, typename Date>
void MergeRecent(
		Pack &remote,
		std::vector<Date> &dates,
		const Pack &local,
		const std::vector<Date> &previous,
		int limit) {
	using Item = typename Pack::value_type;
	auto rows = std::vector<std::pair<Item, Date>>();
	const auto append = [&](const Pack &pack, const auto &times) {
		auto i = size_t();
		for (const auto item : pack) {
			rows.emplace_back(item, i < times.size() ? times[i] : Date());
			++i;
		}
	};
	append(remote, dates);
	append(local, previous);
	std::stable_sort(rows.begin(), rows.end(), [](const auto &a, const auto &b) {
		return a.second > b.second;
	});
	remote.clear();
	dates.clear();
	auto seen = std::set<Item>();
	for (const auto &[item, date] : rows) {
		if (seen.emplace(item).second) {
			remote.push_back(item);
			dates.push_back(date);
			if (limit && int(dates.size()) == limit) {
				break;
			}
		}
	}
}

} // namespace Memo
