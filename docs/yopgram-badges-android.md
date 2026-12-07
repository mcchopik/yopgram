# Yopgram profile badges

The profile integration is implemented in
`TMessagesProj/src/main/java/org/telegram/ui/badges/integration/BadgeStripView.java`.
It adds a Yopgram check to profiles shown in Yopgram and leaves Telegram's own
verification and premium indicators intact. The built-in check is part of the
local app UI; there is no local hide/display setting and it does not create a
public Worker record.

The strip also reads public Creator awards from the badges Worker. Creator is
accepted only when the returned ID is `creator`, and only unexpired awards are
shown. Creator awards are issued manually by an administrator; the app has no
badge request or award screen. Tapping the Creator badge shows its attribution
and expiry details.

`BadgesSession` owns the controller for the selected signed-in account. Profile
lookups run asynchronously, are cancelled on logout/account changes or when the
strip detaches, and use sanitized badge data. The network service is read-only
from the profile UI. Administrative credentials are not included in the app.

## Validation

Run the client transport, cache, lifecycle and Android API compile checks from
the repository root:

```sh
python3 -B TMessagesProj/src/main/java/org/telegram/messenger/badges/tests/test_badges.py
```

The runner uses the local JDK/Gson/Android SDK when available. These tests do not
replace a full Android APK build or on-device visual testing.
