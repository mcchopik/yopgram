package com.exteragram.messenger.utils;

import android.content.Intent;

/** Hook target used by upstream IntentsManager. LaunchActivity routes unhandled intents normally. */
public final class IntentsController {
    private IntentsController() { }
    public static boolean handleIntent(Intent intent) { return false; }
}
