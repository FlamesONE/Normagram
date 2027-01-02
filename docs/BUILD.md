# Сборка Normagram

Понадобятся Git, Python 3 и доступ к GitHub. Все команды начинаются в корне репозитория. Выполните [восстановление исходников](../README.md#start) для выбранной платформы в чистом каталоге. Существующие рабочие копии скрипт не перезаписывает.

## Ключи Telegram

Получите собственные параметры на [my.telegram.org](https://my.telegram.org/apps). Только для персональной сборки Android создайте файл `secrets/telegram-api.properties` и замените оба значения.

```properties
TELEGRAM_API_ID=ваш_числовой_id
TELEGRAM_API_HASH=ваш_хеш_из_32_символов
```

macOS и публичный APK запрашивают эту пару при первом запуске. Держите его и собранные приложения с вашими параметрами вне Git.

## Android

Используйте JDK 21, Android SDK 36, Build Tools 36.0.0 и NDK 27.2.12479018. Задайте `ANDROID_HOME` и `JAVA_HOME`.

```sh
cd android
./gradlew -I gradle/normagram.init.gradle -PnormagramOptimized :TMessagesProj_App:assembleAfatDebug
```

Параметр `normagramOptimized` включает R8. Профиль `TMessagesProj_App/src/main/baseline-prof.txt` помогает Android заранее скомпилировать часто используемый код.

APK для ARM64 появится в `TMessagesProj_App/build/outputs/apk/afat/debug/app.apk`. Это локальная тестовая сборка.

> **Подпись APK.** Вариант AfatDebug использует общедоступный ключ из базовых исходников Telegram. Любой владелец этого ключа может подписать совместимый APK. Для распространения используйте собственный закрытый ключ и отдельный идентификатор пакета. Переход на другой сертификат без совместимой цепочки подписи не обновит уже установленный APK. Сохраните локальную историю перед миграцией.
>
> При проверке сборки 1.0.0 на OnePlus Google Play Protect показал предупреждение. Причина не установлена. Не отключайте защиту. [Информация Google о проверке приложений](https://support.google.com/googleplay/android-developer/answer/2992033).

## macOS

Для Apple Silicon установите Xcode, CMake и зависимости из [инструкции Telegram Desktop](https://github.com/telegramdesktop/tdesktop/blob/9c7a5c6e2981217889822d18931b10a25316fadd/docs/building-mac.md). Запускайте подготовку из корня проекта, чтобы библиотеки лежали рядом с `desktop`.

```sh
./desktop/Telegram/build/prepare/mac.sh
patch -d Libraries/qt_6.12.1/qtbase -p1 < scripts/patches/qtbase-idle-display-link.patch
ninja -C Libraries/qt_6.12.1 qtbase/plugins/platforms/libqcocoa.a
cp Libraries/qt_6.12.1/qtbase/plugins/platforms/libqcocoa.a Libraries/local/Qt-6.12.1/plugins/platforms/
./scripts/build-mac.sh
```

Патч останавливает таймер экрана Qt, когда окну нечего перерисовывать. Без него приложение просыпается на каждый кадр монитора.

Результат — `desktop/out/Release/Normagram.app`.

## Публичные сборки

Храните материалы подписи в закрытом каталоге `secrets` вне Git. Для Android нужны `normagram.p12` с псевдонимом `normagram` и `signing.pass` с паролем хранилища и ключа. Для собственного форка измените пакет, адрес GitHub в Releases.java и URL ленты в public-mac.sh. Повышайте VERSION и код сборки при каждом выпуске.

```sh
(cd android && ./gradlew -I gradle/normagram.init.gradle -PnormagramOptimized -PnormagramPublic -PAPP_PACKAGE=app.normagram.client -PAPP_VERSION_CODE=7497 :TMessagesProj_App:assembleAfatDebug)
./scripts/public-android.sh "$PWD/dist/android"
./scripts/public-mac.sh desktop/out/Release/Normagram.app /path/to/Sparkle "$PWD/dist/mac" 1.2.0 1200
```

Для Mac используйте [Sparkle 2.11.2](https://github.com/sparkle-project/Sparkle/releases/tag/2.11.2) и пару EdDSA в формате Sparkle (`sparkle.key`, `sparkle.pub`). Подписанный appcast.xml и ZIP публикуйте вместе с APK, архивом исходников и SHA256SUMS. Закрытые ключи подписи сохраните для следующих версий.

## Как обновить исходники в Git

В `sources` хранятся новые и изменённые файлы целиком. Изменения конфигурации Android вынесены в отдельный патч без соседних строк с ключами. В каждом `version.json` записаны базовый коммит, локальный коммит и контрольный хеш дерева.

После восстановления изменения уже добавлены в индекс вложенного репозитория. Зафиксируйте их и свою работу внутри него. Затем из корня выполните экспорт для нужной платформы.

```sh
python3 scripts/sources.py export android
git add sources/android
git diff --cached --stat
```

Для macOS замените `android` на `desktop`. Экспорт перезаписывает сгенерированный каталог платформы и останавливается при удалениях или символьных ссылках. Правьте файлы во вложенной рабочей копии. Перед отправкой проверьте изменения на наличие секретов.
