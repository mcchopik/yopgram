package org.telegram.messenger.badges;

/** Fixed local errors; raw server bodies, URLs and exceptions never cross the public API. */
public enum BadgeError {
    INVALID_INPUT, SIGN_IN_REQUIRED, ACCOUNT_CHANGED, DISPLAY_DISABLED, RATE_LIMITED,
    UNAVAILABLE, NETWORK, TIMEOUT, INVALID_RESPONSE, BUSY, CLOSED
}
