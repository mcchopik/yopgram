# Native exteraGram plugin adapter

`ExteraPluginManager` implements the stable asynchronous host API by calling the original
`com.exteragram.messenger.plugins` controller and Python engine. Chaquopy supplies Python 3.11;
the upstream SDK, settings models, dependency installer and native hook runtime are shipped
from `third_party/exteraGram`.

`NativeTelegramHooks` connects Telegram requests, responses, updates, intents and outgoing
message parameters to the original controller. Settings and `.plugin` installation use
`YopgramPluginsFragment` inside the regular Telegram navigation stack.

See [integration documentation](../../../../../../../../../../docs/yopgram-plugins.md) and
[upstream attribution](../../../../../../../../../../third_party/exteraGram/README.md).
