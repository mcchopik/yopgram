package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.YopgramConfig;
import org.telegram.messenger.SharedConfig;

import java.util.ArrayList;
import java.util.Random;

/** One weather simulation behind navigation, including chats, groups, profiles and settings. */
public final class YopgramSnow {
    private static final SnowDrift drift = new SnowDrift();
    private static int clearGeneration;
    private static final java.util.WeakHashMap<View, Boolean> redrawViews = new java.util.WeakHashMap<>();
    private final ArrayList<Flake> flakes = new ArrayList<>();
    private final ArrayList<Flake> recycled = new ArrayList<>();
    private final Random random = new Random();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bank = new Path();
    private final Path highlight = new Path();
    private final Path particle = new Path();
    private static final int[] COLORS = {0xfff5faff, 0xffffa8c5, 0xffdb8135, 0xffffdf84, 0xffff5574, 0xff85caff};
    private int season = -1;
    private float tilt;
    private long lastFrame;
    private float births, windTime;
    private boolean wasEnabled;
    private boolean sweeping;
    private float lastTouchX, lastTouchY;
    private long lastTouchTime;
    private int generation;

    private static final class Flake {
        float x, y, vx, vy, radius, depth, phaseSin, phaseCos, age, volume;
        int kind;
        boolean scattered;
    }

    public static boolean isEnabled() {
        return YopgramConfig.isEnabled(YopgramConfig.Option.SNOWFALL);
    }

    public static void clear() {
        drift.clear();
        clearGeneration++;
        refresh();
    }

    public static void attach(View view) {
        redrawViews.put(view, Boolean.TRUE);
    }

    public static void detach(View view) {
        redrawViews.remove(view);
    }

    public static void refresh() {
        for (View view : redrawViews.keySet()) view.postInvalidateOnAnimation();
    }

    public void pause() {
        lastFrame = 0;
    }

    void setTilt(float value) { tilt = value; }

    private void changeSeason(int next) {
        season = next;
        recycleAll();
        wasEnabled = false;
        particle.rewind();
        if (next == 1) {
            particle.moveTo(0, 1);
            particle.cubicTo(-1.2f, .25f, -.6f, -1.5f, 0, -.7f);
            particle.cubicTo(.6f, -1.5f, 1.2f, .25f, 0, 1);
        } else if (next == 2) {
            particle.moveTo(0, 1);
            particle.quadTo(-1.2f, 0, 0, -1);
            particle.quadTo(1.1f, 0, 0, 1);
        } else if (next == 3) {
            for (int i = 0; i < 8; i++) {
                float radius = (i & 1) == 0 ? 1 : .3f;
                float x = radius * (float) Math.cos(Math.PI * i / 4);
                float y = radius * (float) Math.sin(Math.PI * i / 4);
                if (i == 0) particle.moveTo(x, y); else particle.lineTo(x, y);
            }
        } else if (next == 4) {
            particle.moveTo(0, .9f);
            particle.cubicTo(-1.9f, -.45f, -.5f, -1.4f, 0, -.52f);
            particle.cubicTo(.5f, -1.4f, 1.9f, -.45f, 0, .9f);
        }
        particle.close();
    }

    public void draw(View host, Canvas canvas, int bottomInset) {
        if (!isEnabled()) {
            if (wasEnabled) { recycleAll(); drift.clear(); }
            wasEnabled = false;
            pause();
            return;
        }
        float density = AndroidUtilities.density;
        float width = host.getWidth() / density;
        float height = (host.getHeight() - bottomInset) / density;
        if (width <= 0 || height <= 0) return;
        if (season != YopgramConfig.getSeason()) changeSeason(YopgramConfig.getSeason());
        boolean accumulate = season == 0 && YopgramConfig.isEnabled(YopgramConfig.Option.SNOW_ACCUMULATION);
        if (!accumulate) drift.clear();
        if (generation != clearGeneration) {
            recycleAll();
            births = 0;
            generation = clearGeneration;
        }
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        windTime += dt;
        if (!wasEnabled) {
            // Seed only the falling flakes. The snowbank always grows from actual landings.
            for (int i = 0; i < 45; i++) spawn(width, height, true);
            wasEnabled = true;
        }
        int level = YopgramConfig.getSnowDensity();
        float rate = (level == 0 ? 10 : level == 1 ? 22 : 38) * width / 360;
        if (season != 0) rate *= season == 5 ? 3.5f : .42f;
        births += dt * rate;
        while (births >= 1 && flakes.size() < 420) {
            spawn(width, height, false);
            births--;
        }
        births = Math.min(births, 1);
        float speed = YopgramConfig.getSnowSpeed() == 0 ? .65f
                : YopgramConfig.getSnowSpeed() == 2 ? 1.35f : 1f;
        boolean depth = YopgramConfig.isEnabled(YopgramConfig.Option.SNOW_DEPTH);
        float drag = (float) Math.exp(-dt * .7f);
        float windSin = (float) Math.sin(windTime * .7f);
        float windCos = (float) Math.cos(windTime * .7f);
        int save = canvas.save();
        canvas.scale(density, density);
        canvas.clipRect(0, 0, width, height);
        for (int i = flakes.size() - 1; i >= 0; i--) {
            Flake f = flakes.get(i);
            f.age += dt;
            if (f.scattered) {
                f.vy += 95 * dt;
                f.vx *= drag;
                f.x += f.vx * dt;
                f.y += f.vy * dt;
            } else {
                float layer = depth ? f.depth : 1;
                f.x += (f.vx + tilt + 9 * (windSin * f.phaseCos + windCos * f.phaseSin)) * dt * layer;
                f.y += f.vy * dt * speed * layer;
            }
            if (f.x < -4) f.x += width + 8;
            if (f.x > width + 4) f.x -= width + 8;
            float ground = height - (accumulate ? drift.height(f.x / width) : 0);
            if (f.y >= ground && f.vy > 0) {
                if (accumulate) drift.land(f.x / width, f.volume, width);
                recycle(i);
                continue;
            }
            float particleScale = depth ? f.depth : 1;
            int alpha = (int) (Math.min(1, f.age * 3)
                    * (depth ? 100 + 140 * f.depth : 210)
                    * (.82f + .18f * (float) Math.sin(f.age * 3 + f.phaseCos)));
            paint.setColor(season == 2 && f.kind == 1 ? 0xffffbe42 : COLORS[season]);
            paint.setAlpha(Math.max(0, Math.min(255, alpha)));
            float radius = f.radius * particleScale;
            if (season == 5) {
                paint.setStrokeWidth(Math.max(.6f, radius * .6f));
                canvas.drawLine(f.x, f.y, f.x + (tilt + f.vx) * .025f, f.y + radius * 6, paint);
            } else if (season != 0) {
                canvas.save();
                canvas.translate(f.x, f.y);
                canvas.rotate((season == 4 ? 14 : 56) * (windSin * f.phaseCos + windCos * f.phaseSin));
                canvas.scale(radius * 3, radius * 3);
                canvas.drawPath(particle, paint);
                canvas.restore();
            } else if (f.kind == 1 && radius > 1.05f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(.45f, radius * .28f));
                for (int ray = 0; ray < 3; ray++) {
                    double angle = ray * Math.PI / 3.0 + f.phaseCos * .15;
                    float dx = (float) Math.cos(angle) * radius;
                    float dy = (float) Math.sin(angle) * radius;
                    canvas.drawLine(f.x - dx, f.y - dy, f.x + dx, f.y + dy, paint);
                }
                paint.setStyle(Paint.Style.FILL);
            } else {
                canvas.drawCircle(f.x, f.y, radius, paint);
            }
        }
        if (accumulate) {
            drift.step(dt);
            bank.rewind();
            highlight.rewind();
            float previousX = 0, previousY = height - drift.height(0);
            bank.moveTo(0, height);
            bank.lineTo(0, previousY);
            highlight.moveTo(0, previousY);
            int segments = 127;
            for (int i = 1; i <= segments; i++) {
                float x = width * i / segments;
                float y = height - drift.height(x / width);
                float middle = (previousX + x) * .5f;
                bank.cubicTo(middle, previousY, middle, y, x, y);
                highlight.cubicTo(middle, previousY, middle, y, x, y);
                previousX = x;
                previousY = y;
            }
            bank.lineTo(width, height);
            bank.close();
            paint.setColor(0xecdeebf5);
            canvas.drawPath(bank, paint);
            paint.setColor(0xeaffffff);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(.9f);
            canvas.drawPath(highlight, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        canvas.restoreToCount(save);
        if (SharedConfig.getDevicePerformanceClass() == SharedConfig.PERFORMANCE_CLASS_LOW) host.postInvalidateDelayed(33);
        else host.postInvalidateOnAnimation();
    }

    public boolean onTouch(View host, MotionEvent event, int bottomInset) {
        if (!isEnabled() || season != 0 || !YopgramConfig.isEnabled(YopgramConfig.Option.SNOW_ACCUMULATION)) return false;
        float density = AndroidUtilities.density;
        float width = host.getWidth() / density;
        float floor = (host.getHeight() - bottomInset) / density;
        if (width <= 0) return false;
        float x = event.getX() / density, y = event.getY() / density;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float height = drift.height(x / width);
            sweeping = height > 1.5f && y >= floor - height - 3 && y <= floor;
            lastTouchX = x;
            lastTouchY = y;
            lastTouchTime = event.getEventTime();
            return sweeping;
        }
        if (!sweeping) return false;
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            float seconds = Math.max(.008f, (event.getEventTime() - lastTouchTime) / 1000f);
            float vx = Math.max(-650, Math.min(650, (x - lastTouchX) / seconds));
            float vy = Math.max(-450, Math.min(-45, (y - lastTouchY) / seconds - 90));
            float radius = 14 + Math.min(14, Math.abs(vx) * .02f);
            if (y > floor - 90) {
                float volume = drift.sweep(lastTouchX, x, radius, .75f, width);
                int count = Math.min(32, (int) (volume / 4));
                for (int i = 0; i < count && flakes.size() < 480; i++) {
                    Flake f = obtain();
                    f.x = Math.max(0, Math.min(width, x + (random.nextFloat() - .5f) * radius * 2));
                    f.y = floor - drift.height(f.x / width) - 2;
                    f.vx = vx * .4f + (random.nextFloat() - .5f) * 75;
                    f.vy = vy * (.4f + random.nextFloat() * .4f);
                    f.radius = .8f + random.nextFloat() * 1.4f;
                    f.depth = .7f;
                    f.age = 1;
                    f.kind = 0;
                    f.volume = volume / Math.max(1, count) * .15f;
                    f.scattered = true;
                    flakes.add(f);
                }
            }
            lastTouchX = x;
            lastTouchY = y;
            lastTouchTime = event.getEventTime();
            refresh();
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) sweeping = false;
        return true;
    }

    private Flake obtain() {
        Flake flake = recycled.isEmpty() ? new Flake() : recycled.remove(recycled.size() - 1);
        flake.scattered = false;
        return flake;
    }

    private void recycle(int index) {
        Flake flake = flakes.get(index);
        int last = flakes.size() - 1;
        if (index != last) flakes.set(index, flakes.get(last));
        flakes.remove(last);
        recycled.add(flake);
    }

    private void recycleAll() {
        recycled.addAll(flakes);
        flakes.clear();
    }

    private void spawn(float width, float height, boolean seed) {
        Flake f = obtain();
        f.x = random.nextFloat() * width;
        f.y = seed ? random.nextFloat() * height * .9f : -4;
        f.vx = -4 + random.nextFloat() * 8;
        f.vy = 24 + random.nextFloat() * 16;
        if (season == 5) { f.vy *= 10; f.vx -= 24; }
        f.radius = .7f + random.nextFloat() * 1.5f;
        f.kind = random.nextInt(10) < 3 ? 1 : 0;
        f.depth = .4f + random.nextFloat() * .6f;
        float phase = random.nextFloat() * 6.28f;
        f.phaseSin = (float) Math.sin(phase);
        f.phaseCos = (float) Math.cos(phase);
        f.age = seed ? 1 : 0;
        f.volume = .8f + random.nextFloat() * 1.2f;
        flakes.add(f);
    }

}
