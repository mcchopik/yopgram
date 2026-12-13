package org.telegram.messenger;

import android.content.Context;

import com.google.firebase.FirebaseApp;

import java.util.function.Supplier;

/** The fork can run without Google Services resources, including in secondary processes. */
public final class YopgramFirebase {
    private YopgramFirebase() {}

    public static <T> T optional(Supplier<T> component) {
        Context context = ApplicationLoader.applicationContext;
        if (context == null) return null;
        try {
            // initializeApp is idempotent and returns null when google_app_id is absent.
            if (FirebaseApp.initializeApp(context) == null) return null;
            return component.get();
        } catch (RuntimeException error) {
            // One unavailable component must not prevent other services or login from starting.
            FileLog.e(error);
            return null;
        }
    }
}
