package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import org.telegram.messenger.ApplicationLoader;

/** External file entry point. All UI and passcode handling belong to LaunchActivity. */
public final class YopgramPluginsActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ApplicationLoader.postInitApplication();
        Intent source = getIntent();
        Intent launch = new Intent().setClassName(getPackageName(), "org.telegram.ui.LaunchActivity")
                .setAction("org.telegram.messenger.YOPGRAM_PLUGINS")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (source != null && Intent.ACTION_VIEW.equals(source.getAction()) && source.getData() != null) {
            String scheme = source.getData().getScheme();
            if ("content".equals(scheme) || "file".equals(scheme)) {
                launch.setData(source.getData());
                launch.setClipData(source.getClipData());
            }
        }
        startActivity(launch);
        finish();
    }
}
