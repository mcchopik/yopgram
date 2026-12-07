// SPDX-License-Identifier: GPL-2.0-or-later
// Portable compilation only. The Android constructor is intentionally unavailable in JVM tests.
package org.telegram.messenger.plugins.yougram;
final class AndroidPluginPlatform implements YougramPluginManager.Platform {
    AndroidPluginPlatform(android.content.Context context) { throw new UnsupportedOperationException(); }
    static java.util.List<String> processAbis() { throw new UnsupportedOperationException(); }
    public String appVersion() { throw new UnsupportedOperationException(); }
    public int sdk() { throw new UnsupportedOperationException(); }
    public String language() { throw new UnsupportedOperationException(); }
    public void toast(String id, String title, String message) { throw new UnsupportedOperationException(); }
    public void log(String id, int level, String message) { throw new UnsupportedOperationException(); }
}
