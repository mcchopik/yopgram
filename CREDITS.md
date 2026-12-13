# Авторы и компоненты

Yopgram — самостоятельный изменённый клиент. Названия исходных проектов указывают происхождение компонентов и не означают одобрение со стороны их авторов.

## Telegram for Android

Основой клиента служит [Telegram for Android](https://github.com/TelegramMessenger/Telegram-Android). Исходные уведомления об авторстве сохранены в файлах; основная лицензия репозитория находится в [LICENSE](LICENSE). Telegram API и MTProto принадлежат соответствующим правообладателям.

## exteraGram

Система Python-модулей использует исходники [exteraGram](https://github.com/exteraSquad/exteraGram) на ревизии `b4d852f48f2734a0bee1a74a0939be621612262a`. Copyright @exteraGram, 2022–2026.

Актуальная сборка использует полный исходник этой ревизии из подмодуля `extera`. Изменения Yopgram применяются скриптом `tools/prepare_extera.py`; Python SDK и интерфейс управления плагинами остаются исходными, а в контроллере и движке есть только узкие проверки запуска SDK. Распределение текста распознавания во время записи использует `DictationTranscript` из Telegram 13.4.4; исправления частоты кадров камеры перенесены из Telegram 13.4.6 (`4a0740dc2a41e53bbb563eee9dafdcf3999bb8d7`).

Контроллер, Python SDK, движок, модели настроек и связанные компоненты распространяются по GPL версии 3 или новее с дополнительными условиями указания авторства. См. [лицензию](third_party/exteraGram/LICENSE), [дополнительные условия](third_party/exteraGram/ADDITIONAL_TERMS.md) и [описание адаптации](third_party/exteraGram/README.md). Исходные пути и контрольные суммы записаны в [UPSTREAM.json](third_party/exteraGram/UPSTREAM.json).

Chaquopy, ExteraHook, LSPlant, ShadowHook, DexMaker, MVEL и SimpliFiles сохраняют собственные лицензии и уведомления.

Сведения о сторонних пакетах из Beta 53 сохранены в [описании архива](third_party/yopgram-functions/README.md). В текущем APK используются встроенные функции Android.

## Telegram для iOS

Ориентиром для переходов служат [параметры пружины](https://github.com/TelegramMessenger/Telegram-iOS/blob/master/submodules/Display/Source/NavigationTransitionSpring.swift) и [расчёт параллакса](https://github.com/TelegramMessenger/Telegram-iOS/blob/master/submodules/Display/Source/NavigationTransitionCoordinator.swift) из Telegram для iOS. В Yopgram движение рассчитывает AndroidX SpringForce.

Экран чатов и ячейки списка адаптируют Android-порты `IosChatMessageCell`, `IosDialogCell` и `IosMetrics` из [Ghymegram](https://github.com/mcchopik/Ghymegram), ревизия `d0054db862ce5824e2c976a129566e67e4a97b3d`. UIKit-компоненты и жесты подключены к существующему Android-интерфейсу, а не запускаются как iOS-код.

## Yougram

Оформление списка чатов адаптирует визуальные решения [Yougram](https://github.com/julfy-0/Yougram) на ревизии `636782ab13d0e9522a3d4d186cac91fb6d161d8d`, в частности `ChatListScreen.kt` и `core/ui/ScrollAppear.kt`. Android-реализация Yopgram использует существующий Canvas-интерфейс Telegram.

Отдельный нативный хост реализует интерфейс `.ygplugin`; его происхождение и ограничения описаны в [документации хоста](TMessagesProj/jni/yopgram_plugins/README.md).

## Темы и остальные зависимости

AMOLED-тема использует встроенную Telegram Night с собственными изменениями чёрных поверхностей. Сторонняя тема `SuperAMOLED.attheme` в поставку не включена.

Уведомления об авторстве, лицензии библиотек и подмодулей сохраняются в соответствующих каталогах проекта.
