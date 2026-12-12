package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.SharedConfig;

/** A separate display list keeps snow animation from invalidating the navigation tree. */
public final class YopgramSnowView extends View {
    private static final YopgramSnow snow = new YopgramSnow();
    private boolean active;
    private int bottomInset;

    public YopgramSnowView(Context context) {
        super(context);
        // This is a wallpaper layer. It must never consume taps meant for chats or controls.
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setActive(boolean value) {
        if (active == value) return;
        active = value;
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
        if (active && !SharedConfig.appLocked && getWindowVisibility() == VISIBLE) snow.draw(this, canvas, bottomInset);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return active && !SharedConfig.appLocked && snow.onTouch(this, event, bottomInset);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        YopgramSnow.attach(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        YopgramSnow.detach(this);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && active) invalidate();
    }
}
