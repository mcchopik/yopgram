package com.exteragram.messenger.utils.text;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

/** Client name used by the original Extera version formatter. */
public final class LocaleUtils {
    private LocaleUtils() { }
    public static String getAppName() { return LocaleController.getString(R.string.AppName); }
}
