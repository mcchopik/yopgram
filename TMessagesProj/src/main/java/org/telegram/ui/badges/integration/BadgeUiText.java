package org.telegram.ui.badges.integration;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.badges.BadgeError;

/** Fixed, localized UI messages. Never interpret a server string as a resource key. */
final class BadgeUiText {
    private BadgeUiText() { }

    static String error(BadgeError error) {
        int resource;
        switch (error) {
            case SIGN_IN_REQUIRED: resource = R.string.YopgramBadgeSignIn; break;
            case ACCOUNT_CHANGED: resource = R.string.YopgramBadgeAccountChanged; break;
            case RATE_LIMITED: resource = R.string.YopgramBadgeRateLimited; break;
            case BUSY: resource = R.string.YopgramBadgeBusy; break;
            case UNAVAILABLE: case CLOSED: resource = R.string.YopgramBadgeUnavailable; break;
            case INVALID_INPUT: resource = R.string.YopgramBadgeSelect; break;
            case DISPLAY_DISABLED: resource = R.string.YopgramBadgeDisplayDisabled; break;
            default: resource = R.string.YopgramBadgeReceiptUnknown; break;
        }
        return LocaleController.getString(resource);
    }
}
