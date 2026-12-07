# Yopgram profile badges

`ProfileBadgeBinding` attaches the existing check artwork beside the profile name, next
to Telegram's premium / emoji status. Telegram verification and scam labels are retained.
There is no extra profile row or local hide-badge setting.

The current signed-in identity is known locally to use Yopgram. Other profiles receive a
client badge only when the public badges Worker returns a live `yopgram` or `creator`
record for that exact Telegram user ID. Empty responses and failures never award membership.
Creator has the same check with a small star; tapping it displays “Yopgram developer” in
a bottom bulletin. Expired records are removed and stale account callbacks are discarded.

Remote membership must be confirmed by the service operator. A Telegram user object does
not identify its client app. No unsigned client self-registration is accepted; automatic
cross-device membership discovery needs a server-side Telegram identity verification flow.
Administrative credentials are never included in the APK.

Client tests:

```
python3 -B TMessagesProj/src/main/java/org/telegram/messenger/badges/tests/test_badges.py
```
