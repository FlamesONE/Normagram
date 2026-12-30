#pragma once

namespace Memo {

[[nodiscard]] QString Plural(qint64 count, const char *key);
[[nodiscard]] QString Text(const char *key);
[[nodiscard]] rpl::producer<QString> Phrase(const char *key);

} // namespace Memo
