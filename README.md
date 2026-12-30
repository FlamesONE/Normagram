<div align="center">
  <img src="docs/brand/icon.svg" width="108" alt="">
  <h1>Normagram</h1>
  <p>Неофициальный клиент Telegram для Android и macOS</p>
  <p><strong>Локальная история · Копии чатов · Видеосообщения</strong></p>
  <a href="#start">Быстрый старт</a> · <a href="docs/BUILD.md">Сборка</a> · <a href="docs/UX.md">Интерфейс</a> · <a href="docs/DESIGN.md">Архитектура</a>
</div>

---

### [Релизы и обновления](https://github.com/FlamesONE/Normagram/releases/latest)

[Android ARM64 · APK](https://github.com/FlamesONE/Normagram/releases/latest/download/Normagram-Android-arm64.apk) · [macOS 12+ · Apple Silicon](https://github.com/FlamesONE/Normagram/releases/latest/download/Normagram-macOS-arm64.zip) · [SHA-256](https://github.com/FlamesONE/Normagram/releases/latest/download/SHA256SUMS)

При первом запуске введите свои **API ID и API hash** из [API development tools](https://my.telegram.org/apps). Параметры хранятся локально. Для входа в Telegram потребуется обычная авторизация.

* **Android.** Публичная версия устанавливается отдельно от тестовой 1.0.0. Сохраните старое приложение с локальной историей. Новые версии загружаются автоматически в безлимитной сети. Клиент сверяет SHA-256, подпись APK и код версии. Android может запросить разрешение и подтверждение установки.
* **Mac.** Перенесите приложение в «Программы». Для проверки и загрузки подписанных обновлений используется Sparkle. Сборка без Apple Developer ID и нотарификации, поэтому Gatekeeper может заблокировать первый запуск.

Плановая проверка GitHub выполняется примерно раз в сутки при использовании клиента. GitHub получает IP-адрес и версию клиента. На Android можно проверить обновления вручную. Исходники и контрольные суммы приложены к релизу.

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

### Android

- При прокрутке переписки открытая клавиатура скрывается. Черновик остаётся в поле ввода.
- В фоне клиент освобождает часть кэша изображений и анимаций. HTML-виджеты запускаются по запросу.
- В разделе «Инструменты» нажмите «Ждёт новые сообщения», чтобы настроить служебное уведомление отдельно от сообщений чатов.
- Значок Telegram в оформлении использует системную светлую или тёмную тему. На macOS вариант в Dock зависит от темы клиента.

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

Далее [соберите приложение](docs/BUILD.md).

### Исходники

| Платформа | Базовая версия | Код Normagram | Лицензия |
| --- | --- | --- | --- |
| Android · ARM64 | [Telegram 13.4.6](https://github.com/TelegramMessenger/Telegram-Android/tree/4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7) | [Android](sources/android/src) · [Архив](sources/android/src/TMessagesProj/src/main/java/org/telegram/memo) | [GPL v2](sources/android/LICENSE) |
| macOS · Apple Silicon | [Telegram Desktop 7.5.4](https://github.com/telegramdesktop/tdesktop/tree/be80088b699f1e9e3f1a1c1f9cc7302d97978441) | [Desktop](sources/desktop/src) · [Архив](sources/desktop/src/Telegram/SourceFiles/memo) | [GPL v3](sources/desktop/LICENSE) |

[План функций](docs/FEATURES.md) и [сценарии интерфейса](docs/UX.md) включают идеи в разработке. Реализованные изменения находятся в каталоге [sources](sources).

Normagram — независимый проект на основе открытого кода Telegram Android и Telegram Desktop.
