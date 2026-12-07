<p align="center">
  <img src="TMessagesProj/src/main/res/drawable-nodpi/yopgram_launcher_white.png" width="128" height="128" alt="Иконка Yopgram">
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
  <a href="https://t.me/yopgram">Канал и поддержка</a> ·
  <a href="https://t.me/Yopgrammodules">Модули</a>
</p>

## Что есть в Yopgram

- Собственное оформление списка чатов и экрана входа, анимации и переключение папок свайпом.
- AMOLED-тема и настройки размытия и визуальных эффектов.
- Настройка скрытия номера телефона, включая код страны.
- Две иконки приложения: белый и бирюзовый самолёт.
- Менеджер Python-модулей `.plugin` на основе исходников exteraGram: установка, включение, настройки и удаление.
- Значки Yopgram возле имени профиля.
- Проверка и установка обновлений из настроек клиента.

Дополнительные параметры находятся в **Настройки → Yopgram**.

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

Ветка `main` содержит Android-клиент. Инструкции для разработчиков находятся в [руководстве по сборке](docs/build.md); устройство модулей описано в [документации Extera-интеграции](docs/yopgram-plugins.md).

Yopgram — самостоятельный изменённый клиент, не связанный с командой Telegram или exteraGram. Проект основан на [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android) и использует компоненты [exteraGram](https://github.com/exteraSquad/exteraGram). Подробности, авторство и условия лицензирования — в [CREDITS.md](CREDITS.md), [LICENSE](LICENSE) и лицензиях соответствующих компонентов.
