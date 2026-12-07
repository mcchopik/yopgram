# JNI resolves NativeBridge and its callbacks by their original names.
-keep class org.telegram.messenger.plugins.yougram.NativeBridge { *; }

# Public entry points for the separately integrated settings screen.
-keep class org.telegram.messenger.plugins.YopgramPluginController { public *; }
-keep class org.telegram.ui.YopgramPluginsActivity { *; }
-keep class com.exteragram.** { *; }
-keep class de.robv.android.xposed.** { *; }
