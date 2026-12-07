package org.telegram.ui.badges;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.badges.BadgeError;

/** Reuses existing resources; badge-specific copy is English until localization is integrated. */
final class BadgeUiText {
    static String existing(int resource, String fallback) {
        try {
            String text = LocaleController.getString(resource);
            if (text != null && !text.isEmpty() && !text.startsWith("LOC_ERR")) return text;
        } catch (RuntimeException ignored) {
        }
        return fallback;
    }

    static String error(BadgeError error) {
        switch (error) {
            case SIGN_IN_REQUIRED: return "Sign in to request a badge.";
            case ACCOUNT_CHANGED: return "The account changed. Open this screen again for the current account.";
            case RATE_LIMITED: return "Too many badge requests. Try again later; the limit may last an hour or longer.";
            case BUSY: return "Another badge operation is in progress. Try again later.";
            case UNAVAILABLE: return "The badge service is unavailable. Try again later.";
            case CLOSED: return "The badge service is closed. Open this screen again.";
            case INVALID_INPUT: return "Select an available badge.";
            case DISPLAY_DISABLED: return "Badge display is disabled on this device.";
            default: return "Could not confirm receipt. The service may have received the request. Try again later.";
        }
    }
}
