// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;
import android.widget.Toast;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class AndroidPluginPlatform implements YougramPluginManager.Platform {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());

    AndroidPluginPlatform(Context context) { this.context = context.getApplicationContext(); }

    static List<String> processAbis() {
        return Arrays.asList(Process.is64Bit() ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS);
    }

    @Override public String appVersion() {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (Exception e) { return ""; }
    }

    @Override public int sdk() { return Build.VERSION.SDK_INT; }
    @Override public String language() { return Locale.getDefault().toLanguageTag(); }

    @Override public void toast(String pluginId, String title, String message) {
        String text = title.isEmpty() ? message : message.isEmpty() ? title : title + ": " + message;
        main.post(() -> Toast.makeText(context, text, Toast.LENGTH_LONG).show());
    }

    @Override public void log(String pluginId, int level, String message) {
        Log.println(new int[]{Log.DEBUG, Log.INFO, Log.WARN, Log.ERROR}[level], "YougramPlugins", "[" + pluginId + "] " + message);
    }
}
