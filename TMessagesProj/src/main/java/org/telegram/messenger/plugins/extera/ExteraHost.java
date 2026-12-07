/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See the app runtime's NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

/** Host callbacks run on the plugin worker. Implementations must marshal Android UI work themselves. */
public interface ExteraHost {
    /** Return a JSON value, or throw for an unavailable API. Never wait for this runtime here. */
    String call(String pluginId, String method, String payloadJson) throws Exception;

    void log(String pluginId, String level, String message);

    /** Includes a bounded Python traceback. Callback failures are logged by the bridge. */
    void onError(String pluginId, String phase, String traceback);
}
