#pragma once

#include <QtCore/QScopedValueRollback>
#include <optional>

namespace Memo {

class Reconciliation final {
public:
	explicit Reconciliation(int stateDate = 0) : _restore(_date, stateDate) {
	}

	[[nodiscard]] static bool active() {
		return _date.has_value();
	}

	[[nodiscard]] static int stateDate() {
		return _date.value_or(0);
	}

private:
	inline static thread_local std::optional<int> _date;
	QScopedValueRollback<std::optional<int>> _restore;
};

} // namespace Memo
