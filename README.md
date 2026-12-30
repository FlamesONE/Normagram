<div align="center">
  <img src="docs/brand/icon.svg" width="108" alt="">
  <h1>Normagram</h1>
  <p>Неофициальный клиент Telegram для Android и macOS</p>
  <p><strong>Локальная история · Копии чатов · Видеосообщения</strong></p>
  <a href="#start">Быстрый старт</a> · <a href="docs/BUILD.md">Сборка</a> · <a href="docs/UX.md">Интерфейс</a> · <a href="docs/DESIGN.md">Архитектура</a>
</div>

---

### Что умеет Normagram

| | Возможности |
| --- | --- |
| **История** | Посмотреть сохранённую версию сообщения после правки или удаления. Найти его в локальном архиве. |
| **Копии чатов** | Сохранить переписку с доступными вложениями и открыть её в привычном окне чата. |
| **Сообщения** | Добавить личную заметку, поставить напоминание или сделать снимок сообщения. |
| **Оформление** | Настроить ширину сообщений, скругление пузырей и вид удалённых сообщений. |

> Локальная история хранится на устройстве. Клиент может показать только те версии и файлы, которые успел сохранить. Экспортированные копии могут содержать личную переписку.

### Кружки на macOS

Нажмите на кружок в чате, чтобы плавно увеличить его до ширины сообщения. Во время паузы он остаётся крупным. После остановки кружок плавно уменьшается.

### Кружки на Android

Откройте **Normagram → Стикеры и медиа → Видеосообщения** и включите **Ускорение 1,5×**.

Записывайте до **90 секунд**. В готовом кружке они займут **60 секунд**. Голос сохранит высоту, а получателю не потребуется менять скорость воспроизведения. Ускорение действует и на короткие записи.

Камера начинает запись с фронтального объектива. Масштаб можно менять во время съёмки и сохранять при фиксации кнопки записи.

<a id="start"></a>
### Быстрый старт

Выберите платформу. Скрипт загрузит закреплённую версию Telegram, применит изменения Normagram и сверит хеш дерева исходников.

```sh
git clone https://github.com/FlamesONE/Normagram.git
cd Normagram
python3 scripts/sources.py restore android
# Для macOS
python3 scripts/sources.py restore desktop
```

Далее [подготовьте API ID и соберите приложение](docs/BUILD.md).

### Исходники

| Платформа | Базовая версия | Код Normagram | Лицензия |
| --- | --- | --- | --- |
| Android · ARM64 | [Telegram 13.4.6](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) | [Android](sources/android/src) · [Архив](sources/android/src/TMessagesProj/src/main/java/org/telegram/memo) | [GPL v2](sources/android/LICENSE) |
| macOS · Apple Silicon | [Telegram Desktop 7.5.4](https://github.com/telegramdesktop/tdesktop/tree/be80088b699f1e9e3f1a1c1f9cc7302d97978441) | [Desktop](sources/desktop/src) · [Архив](sources/desktop/src/Telegram/SourceFiles/memo) | [GPL v3](sources/desktop/LICENSE) |

[План функций](docs/FEATURES.md) и [сценарии интерфейса](docs/UX.md) включают идеи в разработке. Реализованные изменения находятся в каталоге [sources](sources).

Normagram — независимый проект на основе открытого кода Telegram Android и Telegram Desktop.
