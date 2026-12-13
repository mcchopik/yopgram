package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.view.Surface;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.YopgramConfig;

/** A separate display list keeps snow animation from invalidating the navigation tree. */
public final class YopgramSnowView extends View implements SensorEventListener {
    private static final YopgramSnow snow = new YopgramSnow();
    private SensorManager sensors;
    private boolean tiltRequested;
    private float wind;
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
        if (!active) { listen(false); snow.pause(); }
        invalidate();
    }

    public void setBottomInset(int value) {
        if (bottomInset != value) {
            bottomInset = value;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        boolean visible = active && !SharedConfig.appLocked && getWindowVisibility() == VISIBLE;
        listen(visible && YopgramSnow.isEnabled() && YopgramConfig.isEnabled(YopgramConfig.Option.SEASON_TILT));
        if (visible) {
            snow.setTilt(wind);
            snow.draw(this, canvas, bottomInset);
        }
    }

    public void observeTouch(MotionEvent event) {
        if (active && !SharedConfig.appLocked) snow.onTouch(this, event, bottomInset);
    }

    private void listen(boolean enabled) {
        if (tiltRequested == enabled) return;
        tiltRequested = enabled;
        if (!enabled) {
            if (sensors != null) sensors.unregisterListener(this);
            wind = 0;
            return;
        }
        sensors = getContext().getSystemService(SensorManager.class);
        if (sensors == null) return;
        Sensor sensor = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (sensor == null) sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override public void onSensorChanged(SensorEvent event) {
        if (!tiltRequested || getDisplay() == null) return;
        float x = event.values[0], y = event.values[1];
        switch (getDisplay().getRotation()) {
            case Surface.ROTATION_90: x = -y; break;
            case Surface.ROTATION_180: x = -x; break;
            case Surface.ROTATION_270: x = y; break;
        }
        wind += .18f * (Math.max(-85, Math.min(85, -x * 12)) - wind);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        YopgramSnow.attach(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        listen(false);
        YopgramSnow.detach(this);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE && active) invalidate();
        else listen(false);
    }
}
