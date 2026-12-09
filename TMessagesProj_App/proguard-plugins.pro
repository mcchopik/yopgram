# JNI resolves NativeBridge and its callbacks by their original names.
-keep class org.telegram.messenger.plugins.yougram.NativeBridge { *; }

# Public entry points for the separately integrated settings screen.
-keep class org.telegram.messenger.plugins.YopgramPluginController { public *; }
-keep class org.telegram.ui.YopgramPluginsActivity { *; }
-keep class com.exteragram.** { *; }
-keep class de.robv.android.xposed.** { *; }

# Python plugins resolve host classes, private fields and hook targets dynamically.
# Preserve names and implementations: shrinking can remove reflective-only targets,
# while inlining or rewriting a target bypasses ART hooks and Python reflection.
-keep class !org.telegram.messenger.R,!org.telegram.messenger.R$*,org.telegram.messenger.** { *; }
-keep class org.telegram.ui.** { *; }
-keep class org.telegram.utils.** { *; }
-keep class org.telegram.messenger.R
-keep class org.telegram.messenger.R$* { public static <fields>; }
-keepattributes Signature,InnerClasses,EnclosingMethod

# The original SDK generates Java subclasses and expressions at runtime.
-keep class org.mvel2.** { *; }
-dontwarn org.mvel2.**
-dontwarn java.awt.Component
-dontwarn javax.script.**
-keep class com.android.dx.** { *; }
-keep class okhttp3.** { *; }
-keep class androidx.core.content.FileProvider { *; }
