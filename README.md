<p align="center">
  <img src="docs/images/icon-white.png" width="128" height="128" alt="Круглая иконка Yopgram">
</p>

<h1 align="center">Yopgram</h1>

<p align="center">
  Неофициальный Telegram-клиент для Android с собственным оформлением и поддержкой модулей.
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/actions/workflows/android.yml?query=branch%3Amain"><img src="https://github.com/mcchopik/yopgram/actions/workflows/android.yml/badge.svg?branch=main" alt="Сборка Android"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 7.0 и новее">
  <img src="https://img.shields.io/badge/ABI-arm64--v8a-64748b" alt="ARM64">
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/releases">Скачать APK</a> ·
  <a href="https://github.com/mcchopik/yopgram/tree/tdesktop-port">Desktop</a> ·
  <a href="https://t.me/yopgram">Канал и поддержка</a> ·
  <a href="https://t.me/Yopgrammodules">Модули</a>
</p>

![Чаты, оформление и модули Yopgram](docs/images/features.svg)

*Иллюстрация возможностей. Вид интерфейса зависит от темы и версии приложения.*

## Возможности

| Функция | Что она даёт |
| --- | --- |
| **Собственный интерфейс** | Оформление списка чатов, скруглённые элементы, анимации и экран входа в стиле Yopgram. |
| **Папки свайпом** | Переключение между папками чатов горизонтальным жестом. |
| **Темы и эффекты** | AMOLED-тема, выбор интенсивности размытия и дополнительные настройки визуальных эффектов. |
| **Скрытие номера** | Настройка отображения номера телефона, включая код страны. |
| **Python-модули** | Импорт `.plugin`, включение и отключение, настройки и удаление через менеджер на основе исходников exteraGram. |
| **Значки профиля** | Значок Yopgram возле имени; для чужих профилей нужна подтверждённая запись сервиса значков. |
| **Обновления** | Проверка новых версий, загрузка APK и переход к установке из настроек клиента. |

Дополнительные параметры находятся в **Настройки → Yopgram**. Модули выполняются с правами приложения — устанавливайте файлы из источников, которым доверяете.

Новая сборка использует полный исходник exteraGram с отдельным разделом Yopgram и прежним оформлением списка чатов. Дублирующиеся параметры находятся в исходных настройках exteraGram. Добавлены расшифровка голоса во время записи с моделью распознавания exteraGram и загрузка обновлений через фоновую службу. Устройство интеграции описано в [руководстве](docs/extera-integration.md).

## Две иконки на выбор

<p align="center">
  <img src="docs/images/icon-white.png" width="164" height="164" alt="Белая круглая иконка Yopgram по умолчанию">
  &nbsp;&nbsp;
  <img src="docs/images/icon-cyan.png" width="164" height="164" alt="Бирюзовая круглая иконка Yopgram">
</p>

<p align="center">Белый самолёт — по умолчанию. Бирюзовый — для яркого акцента.<br>Обе иконки доступны без Premium.</p>

## Скачать и обновить

Откройте [релизы](https://github.com/mcchopik/yopgram/releases), выберите опубликованную **Beta** и скачайте `yopgram.apk`. Готовые Android-сборки рассчитаны на **Android 7.0+** и устройства **ARM64** (`arm64-v8a`). Beta может содержать ошибки.

Для обновления существующей установки Yopgram установите новый APK поверх неё. Встроенный экран обновлений также доступен в настройках клиента.

## Сообщество

| Ссылка | Для чего |
| --- | --- |
| [@yopgram](https://t.me/yopgram) | Основной канал, новости и поддержка |
| [@Yopgrammodules](https://t.me/Yopgrammodules) | Модули для клиента |
| [GitHub Issues](https://github.com/mcchopik/yopgram/issues) | Ошибки и предложения |

В сообщении об ошибке укажите версию Yopgram, версию Android, модель устройства и шаги воспроизведения.

## Исходный код

Ветка `main` содержит Android-клиент. Desktop-версия разрабатывается отдельно в ветке **[tdesktop-port](https://github.com/mcchopik/yopgram/tree/tdesktop-port)**.

Инструкции для разработчиков Android-клиента находятся в [руководстве по сборке](docs/build.md); устройство модулей описано в [документации Extera-интеграции](docs/yopgram-plugins.md).

Yopgram — самостоятельный изменённый клиент, не связанный с командой Telegram или exteraGram. Проект основан на [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android) и использует компоненты [exteraGram](https://github.com/exteraSquad/exteraGram). Подробности, авторство и условия лицензирования — в [CREDITS.md](CREDITS.md), [LICENSE](LICENSE) и лицензиях соответствующих компонентов.
