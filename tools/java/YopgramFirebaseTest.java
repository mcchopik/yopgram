package org.telegram.messenger;

import com.google.firebase.FirebaseApp;

public final class YopgramFirebaseTest {
    private static String unavailable() {
        throw new AssertionError("Component accessed before Firebase initialized");
    }

    public static void main(String[] args) {
        android.content.Context context = ApplicationLoader.applicationContext;
        ApplicationLoader.applicationContext = null;
        assert YopgramFirebase.optional(YopgramFirebaseTest::unavailable) == null;
        ApplicationLoader.applicationContext = context;
        assert YopgramFirebase.optional(YopgramFirebaseTest::unavailable) == null;
        FirebaseApp.broken = true;
        assert YopgramFirebase.optional(YopgramFirebaseTest::unavailable) == null;
        FirebaseApp.broken = false;
        FirebaseApp.configured = true;
        assert YopgramFirebase.optional(() -> { throw new IllegalStateException("Missing Crashlytics"); }) == null;
        assert "analytics".equals(YopgramFirebase.optional(() -> "analytics"));
        assert "messaging".equals(YopgramFirebase.optional(() -> "messaging"));
    }
}
