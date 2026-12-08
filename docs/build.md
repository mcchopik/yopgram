# Сборка Yopgram для Android

## Требования

- JDK 21.
- Python 3.11 для Chaquopy и проверки SDK модулей.
- Android SDK 37.2, Build Tools 36.0.0, NDK 27.2.12479018 и CMake 3.22.1.
- Git с поддержкой подмодулей. Gradle запускается через wrapper из репозитория.

## Подготовка

```sh
git clone --recursive --shallow-submodules https://github.com/mcchopik/yopgram.git
cd yopgram
```

Если репозиторий уже клонирован:

```sh
git submodule update --init --recursive --depth=1
```

Укажите путь Android SDK в `local.properties` (`sdk.dir=...`) либо через `ANDROID_HOME`. Получите собственные `api_id` и `api_hash` на [my.telegram.org](https://my.telegram.org/apps), передайте их через переменные окружения `TG_API_ID` и `TG_API_HASH` и запустите:

```sh
python3.11 tools/configure_telegram_api.py
```

Скрипт меняет локальную копию `BuildVars.java`; значения API не следует коммитить. Для собственного распространяемого форка настройте собственные ключ подписи, Firebase-конфигурацию, идентификатор приложения и адреса обновлений.

## Проверки

```sh
python3.11 -B -m unittest discover -s tools -p 'test_*.py'
PYTHONPATH=third_party/exteraGram/python:third_party/exteraGram/tests \
  python3.11 -B -m unittest discover -s third_party/exteraGram/tests -p 'test_*.py'
git diff --check
```

Переменная `ANDROID_JAR` с путём к `platforms/android-37.2/android.jar` включает дополнительную локальную проверку Java-интеграции.

## Beta APK

```sh
bash ./gradlew :TMessagesProj_App:assembleAfatDebug \
  :TMessagesProj_App:collectAfatDebugApk \
  -Pandroid.injected.build.abi=arm64-v8a \
  -Pandroid.injected.testOnly=false
```

Результат: `TMessagesProj_App/build/ci-apk/afatDebug/yopgram.apk`. Локальная сборка использует версии из `gradle.properties`; CI задаёт номер и имя версии отдельно.

## GitHub Actions

Workflow [Android APK](../.github/workflows/android.yml) запускается при push в `main` либо вручную. Секреты `TG_API_ID` и `TG_API_HASH` задаются в настройках репозитория.

Beta использует `afatDebug` и суффикс `_beta`, Release — `afatRelease`. Публикация выполняется для push в `main`; при ручном запуске требуется параметр `publish=true`. Очереди сборок разделены по ветке и каналу.

Перед публикацией workflow проверяет пакет APK, подпись, номер версии и отсутствие `testOnly`, затем загружает APK в нумерованный релиз и обновляет метаданные канала. Фид Beta — `beta-latest/update-beta.json`, фид Release — `release-latest/update-release.json`. Совместимые обновления Yopgram сохраняют пакет `org.telegram.messenger.beta` и прежний ключ подписи.

Версия APK следует формуле `(7407 + GITHUB_RUN_NUMBER) * 10 + 9`. Проверяйте статус workflow для нужного SHA: успешная сборка предыдущего коммита не подтверждает новый код.
