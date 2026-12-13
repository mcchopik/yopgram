<p align="center">
  <img src="docs/images/icon-white.png" width="128" height="128" alt="Круглая иконка Yopgram">
</p>

<h1 align="center">Yopgram</h1>

<p align="center">
  Неофициальный клиент Telegram для Android на основе exteraGram<br>
  с интерфейсом в стиле iOS и гибкими настройками чатов.
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/actions/workflows/android.yml?query=branch%3Amain"><img src="https://github.com/mcchopik/yopgram/actions/workflows/android.yml/badge.svg?branch=main" alt="Сборка Android"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 7.0 и новее">
  <img src="https://img.shields.io/badge/ABI-arm64--v8a-64748b" alt="ARM64">
</p>

<p align="center">
  <a href="https://github.com/mcchopik/yopgram/releases">Скачать Yopgram</a> ·
  <a href="https://t.me/yopgram">Новости и поддержка</a> ·
  <a href="https://github.com/mcchopik/yopgram/issues">Сообщить об ошибке</a>
</p>

![Чаты, оформление и звонки в Yopgram](docs/images/features.svg)

## Установка

Для Yopgram нужен смартфон или планшет с **Android 7.0 или новее** и поддержкой **ARM64** (`arm64-v8a`).

1. Откройте [выпуски Yopgram](https://github.com/mcchopik/yopgram/releases) и скачайте `yopgram.apk` из последней версии.
2. Откройте файл на устройстве и подтвердите установку. Если Yopgram уже установлен, установите обновление поверх него.
3. Войдите в свой аккаунт Telegram и откройте **Настройки → Yopgram**.

Следующие версии можно загружать прямо из раздела **Обновления**. Загрузка продолжается в фоне, а перед установкой клиент проверяет целостность файла и подпись приложения.

## Что можно настроить

**Оформление.** Стиль iOS включён по умолчанию. Можно отключить его целиком или отдельно настроить анимации прокрутки, блики при касании и стеклянное меню сообщений.

**Чаты.** Выберите время удержания сообщения и фон переписки. Доступны снег, сакура, осенние листья, звёзды, сердца и дождь. Если включить накопление снега, его можно разбрасывать пальцем.

**Голосовые и видеосообщения.** Чтобы видеть расшифровку во время записи, выберите язык и скачайте модель в разделе **exteraGram → Чаты**. В режиме длинных видеосообщений можно записать до пяти минут подряд. Yopgram разделит запись на несколько кружков.

**Профиль и звонки.** Выберите начальную вкладку профиля, настройте отображение номера и ID. Для аудиозвонков можно включить размытый фон из фотографии собеседника и стеклянную панель управления.

## Значок приложения

<p align="center">
  <img src="docs/images/icon-white.png" width="164" height="164" alt="Белая круглая иконка Yopgram по умолчанию">
  &nbsp;&nbsp;
  <img src="docs/images/icon-cyan.png" width="164" height="164" alt="Бирюзовая круглая иконка Yopgram">
</p>

<p align="center">Белый самолёт выбран по умолчанию. В настройках можно выбрать бирюзовый самолёт или любой доступный значок exteraGram.</p>

## О проекте

Новости выходят в [@yopgram](https://t.me/yopgram). Предложения и сообщения об ошибках принимаем в [GitHub Issues](https://github.com/mcchopik/yopgram/issues). Если что-то пошло не так, укажите модель устройства, версии Android и Yopgram и шаги для воспроизведения ошибки.

Yopgram — независимый проект на основе [Telegram для Android](https://github.com/TelegramMessenger/Telegram-Android) и [exteraGram](https://github.com/exteraSquad/exteraGram). В ветке `main` находится Android-клиент. Версия для компьютеров развивается в ветке [tdesktop-port](https://github.com/mcchopik/yopgram/tree/tdesktop-port).

[Как устроена сборка](docs/extera-integration.md) · [Авторы и компоненты](CREDITS.md) · [Лицензия](LICENSE)
