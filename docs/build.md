# Сборка Yopgram для Android

[Android APK](../.github/workflows/android.yml) собирает один файл `yopgram.apk` для **ARM64** (`arm64-v8a`) и Android 7.0 или новее. Для установки поверх прежней версии используются пакет `org.telegram.messenger.beta` и тот же сертификат подписи.

## Запуск в GitHub Actions

1. В настройках репозитория укажите `TG_API_ID` и `TG_API_HASH`, полученные на [my.telegram.org](https://my.telegram.org/apps).
2. Откройте **Actions → Android APK → Run workflow**, выберите ветку и канал. Для ручной публикации из `main` включите `publish`. При отправке изменений в `main` сборка и публикация Beta запускаются автоматически.
3. После успешной проверки скачайте `yopgram.apk` из артефакта запуска или из нумерованного выпуска на странице [Releases](https://github.com/mcchopik/yopgram/releases).

## Исходники и проверки

GitHub Actions загружает закреплённую версию `extera` и её зависимости. Скрипт `tools/prepare_extera.py` переносит в этот каталог исходники и ресурсы Yopgram. Подробности приведены в [описании интеграции](extera-integration.md).

Для сборки используются JDK 21, Python 3.11, Android SDK 37.2, Build Tools 36.0.0, NDK 29.0.14206865 и CMake 3.22.1. Тесты выполняются до компиляции Android. Готовый APK проверяется по идентификатору приложения, версии, подписи, архитектуре, размеру и содержимому ресурсов.

| Канал | Вариант Gradle | Путь к результату внутри `extera/TMessagesProj/build/ci-apk/` |
| --- | --- | --- |
| Beta | `fullAfatDebug` | `fullAfatDebug/yopgram.apk` |
| Release | `fullAfatRelease` | `fullAfatRelease/yopgram.apk` |

Каждый запуск собирает только выбранный канал. Номер версии вычисляется по формуле `(7407 + GITHUB_RUN_NUMBER) * 10 + 9`. Встроенный загрузчик получает ссылку и контрольную сумму APK из `beta-latest/update-beta.json` или `release-latest/update-release.json`.
