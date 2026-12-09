package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.SharedConfig;

/** A separate display list keeps snow animation from invalidating the navigation tree. */
public final class YopgramSnowView extends View {
    private final YopgramSnow snow = new YopgramSnow();
    private boolean active;
    private int bottomInset;

    public YopgramSnowView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
        YopgramSnow.attach(this);
    }

    public void setActive(boolean value) {
        active = value;
        snow.pause();
        if (value) invalidate();
    }

    public void setBottomInset(int value) {
        if (bottomInset != value) {
            bottomInset = value;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (active && !SharedConfig.appLocked) snow.draw(this, canvas, bottomInset);
        else snow.pause();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return active && !SharedConfig.appLocked && snow.onTouch(this, event, bottomInset);
    }
}
