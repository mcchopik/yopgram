// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.io.IOException;

/** Stable error codes are suitable for a UI; messages never include plugin-supplied native pointers. */
public final class PluginException extends IOException {
    private static final long serialVersionUID = 1L;
    public final String code;

    public PluginException(String code, String message) {
        super(message);
        this.code = code;
    }

    public PluginException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }
}
