/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

import android.util.Log;

import java.util.regex.Pattern;

/** Public for Chaquopy's Java reflection. This bridge is an API boundary, not a security sandbox. */
public final class ExteraHostBridge {
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,63}");
    private static final Pattern METHOD = Pattern.compile("[a-z][a-z0-9_.]{0,95}");
    private final ExteraHost host;
    private final Thread worker;

    ExteraHostBridge(ExteraHost host) {
        this.host = host;
        worker = Thread.currentThread();
    }

    private void checkThread() {
        if (Thread.currentThread() != worker) {
            throw new IllegalStateException("Host APIs must run on the extera worker");
        }
    }

    public String call(String pluginId, String method, String payloadJson) throws Exception {
        checkThread();
        if (pluginId == null || !ID.matcher(pluginId).matches()
                || method == null || !METHOD.matcher(method).matches()) {
            throw new IllegalArgumentException("Invalid plugin ID or host method");
        }
        if (payloadJson == null || payloadJson.length() > 65536) {
            throw new IllegalArgumentException("Host request exceeds 64 KiB");
        }
        String result = host.call(pluginId, method, payloadJson);
        if (result == null || result.length() > 65536) {
            throw new IllegalArgumentException("Host response must be JSON within 64 KiB");
        }
        return result;
    }

    public void log(String pluginId, String level, String message) {
        checkThread();
        try {
            host.log(pluginId, level, bounded(message, 8192));
        } catch (RuntimeException e) {
            Log.e("YopgramExtera", "Host log callback failed", e);
        }
    }

    public void onError(String pluginId, String phase, String traceback) {
        checkThread();
        try {
            host.onError(pluginId, phase, bounded(traceback, 16384));
        } catch (RuntimeException e) {
            Log.e("YopgramExtera", "Host error callback failed", e);
        }
    }

    private static String bounded(String value, int max) {
        return value == null ? "" : value.substring(0, Math.min(value.length(), max));
    }
}
