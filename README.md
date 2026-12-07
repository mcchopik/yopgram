<p align="center">
  <img src="docs/images/icon-white.png" width="128" height="128" alt="Иконка Yopgram Desktop">
</p>

<h1 align="center">Yopgram Desktop</h1>

<p align="center">
  Неофициальный Telegram-клиент для Windows 10/11 с оформлением Yopgram и поддержкой модулей.
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/actions/workflows/win.yml?query=branch%3Atdesktop-port"><img src="https://github.com/mcchopik/yopgram/actions/workflows/win.yml/badge.svg?branch=tdesktop-port" alt="Сборка Windows"></a>
  <img src="https://img.shields.io/badge/Windows-10%20%2F%2011-0078D4" alt="Windows 10 и 11">
  <img src="https://img.shields.io/badge/Architecture-x64-64748b" alt="x64">
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/actions/workflows/win.yml?query=branch%3Atdesktop-port">Сборки Windows</a> ·
  <a href="https://github.com/mcchopik/yopgram/tree/main">Android / main</a> ·
  <a href="https://t.me/yopgram">Канал и поддержка</a> ·
  <a href="https://t.me/Yopgrammodules">Модули</a>
</p>

## Возможности

| Функция | Что она даёт |
| --- | --- |
| **Знакомый интерфейс** | Основа официального Telegram Desktop с отдельным разделом Yopgram Settings. |
| **AMOLED-тема** | Встроенная тема с чёрным фоном и тёмными элементами интерфейса. |
| **Прозрачность и фон окна** | Прозрачность от 70 до 100%; системные эффекты Mica/Acrylic на Windows 11 22H2 и новее. Непрозрачные поверхности Qt могут закрывать фон. |
| **Анимации** | Общий переключатель, длительность переходов от 50 до 200%, управление плавной прокруткой чатов и переходами аватаров. |
| **Дополнительные настройки** | Секунды во времени сообщений, точные значения счётчиков, скрытие номера телефона и переход к имени устройства. |
| **Модули Windows** | Поддержка нативных DLL с ABI Yougram 2.4 и переносимых Python-модулей через отдельный процесс CPython 3.11+. |

Дополнительные параметры находятся в **Настройки → Yopgram Settings**. Модули выключены по умолчанию и после включения выполняются с правами пользователя — устанавливайте файлы из источников, которым доверяете.

Порт находится в разработке. Эффекты Android Liquid Glass, значки профилей, автоматическое переключение темы по заряду и Java/JNI-модули пока не перенесены. На Windows 10 доступна прозрачность окна; системный фон Mica/Acrylic требует Windows 11 22H2+. Подробности и ограничения — в [описании порта](README_YOPGRAM.md) и [сравнении с Android](docs/yopgram-android-audit.md).

## Две иконки на выбор

<p align="center">
  <img src="docs/images/icon-white.png" width="164" height="164" alt="Белая круглая иконка Yopgram по умолчанию">
  &nbsp;&nbsp;
  <img src="docs/images/icon-cyan.png" width="164" height="164" alt="Бирюзовая круглая иконка Yopgram">
</p>

Белая и бирюзовая иконки перенесены из актуальной Android-ветки `main`. Обе доступны без Premium в **Настройки → Yopgram Settings → App icon**. Выбор сохраняется и сразу применяется к работающему приложению, панели задач и цветному значку трея. EXE, установщик и существующие закреплённые ярлыки сохраняют белую иконку; монохромный режим трея использует системное оформление.

## Скачать и обновить

Откройте [сборки Windows](https://github.com/mcchopik/yopgram/actions/workflows/win.yml?query=branch%3Atdesktop-port), выберите **успешно завершённый** запуск нужной версии и скачайте артефакт. Процесс сборки настроен на создание клиента x64 Debug и общего установщика для **Windows 10/11 x64**. Наличие исходников не означает, что готовая сборка уже опубликована.

Встроенные обновления от официального Telegram отключены, чтобы они не заменили Yopgram обычным клиентом. Проверка установки и работы на Windows 10/11 необходима перед выпуском релиза.

## Сообщество

| Ссылка | Для чего |
| --- | --- |
| [@yopgram](https://t.me/yopgram) | Основной канал, новости и поддержка |
| [@Yopgrammodules](https://t.me/Yopgrammodules) | Сообщество модулей; совместимость с Windows уточняйте в документации порта |
| [GitHub Issues](https://github.com/mcchopik/yopgram/issues) | Ошибки и предложения |

В сообщении об ошибке укажите версию Yopgram Desktop, версию Windows и шаги воспроизведения.

## Исходный код

Ветка **[tdesktop-port](https://github.com/mcchopik/yopgram/tree/tdesktop-port)** содержит Windows-клиент. Android-версия разрабатывается отдельно в ветке **[main](https://github.com/mcchopik/yopgram/tree/main)**.

```powershell
git clone --branch tdesktop-port --single-branch --recursive https://github.com/mcchopik/yopgram.git yopgram
```

Инструкции для разработчиков находятся в [руководстве по порту](README_YOPGRAM.md) и [подготовке Windows-окружения](docs/building-win.md); устройство модулей описано в [документации плагинов](docs/yopgram-plugins.md).

API ID и API Hash задаются через переменные окружения `TDESKTOP_API_ID` / `TDESKTOP_API_HASH` или локальный файл `.yopgram-build.env`, исключённый из Git. После подготовки зависимостей запустите `Build-Yopgram.ps1` из соответствующего терминала Visual Studio Native Tools.

Yopgram Desktop — самостоятельный изменённый клиент, не связанный с командой Telegram. Порт основан на официальном [Telegram Desktop](https://github.com/telegramdesktop/tdesktop) v7.5.1. Авторство и условия лицензирования — в [исходном README](README_UPSTREAM.md), [LEGAL](LEGAL), [LICENSE](LICENSE) и лицензиях соответствующих компонентов. Telegram Desktop распространяется под GPLv3 с исключением для OpenSSL.
