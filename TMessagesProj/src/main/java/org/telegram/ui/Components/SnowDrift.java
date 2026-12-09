package org.telegram.ui.Components;

import java.util.Arrays;

/** Snow volume in dp, shared by every screen in the activity. No clock or Android dependencies. */
public final class SnowDrift {
    private static final int SAMPLES = 128;
    private static final float MAX_HEIGHT = 44f;
    private final float[] surface = new float[SAMPLES];
    private final float[] settled = new float[SAMPLES];
    private final float[] relaxation = new float[SAMPLES];

    public float height(float fraction) {
        float index = Math.max(0, Math.min(1, fraction)) * (SAMPLES - 1);
        int left = Math.min(SAMPLES - 2, (int) index);
        return surface[left] + (surface[left + 1] - surface[left]) * (index - left);
    }

    public void land(float fraction, float volume, float width) {
        if (width <= 0 || volume <= 0) return;
        float center = Math.max(0, Math.min(1, fraction)) * (SAMPLES - 1);
        float radius = Math.max(2, 12f / width * (SAMPLES - 1));
        int first = Math.max(0, (int) Math.floor(center - radius * 3));
        int last = Math.min(SAMPLES - 1, (int) Math.ceil(center + radius * 3));
        float total = 0;
        for (int i = first; i <= last; i++) {
            float distance = (i - center) / radius;
            relaxation[i] = Math.abs(distance) < 3 ? (float) Math.exp(-distance * distance * .5f) : 0;
            total += relaxation[i];
        }
        float cellWidth = width / (SAMPLES - 1);
        for (int i = first; i <= last; i++) {
            settled[i] = Math.min(MAX_HEIGHT, settled[i] + volume * relaxation[i] / (total * cellWidth));
        }
    }

    /** Cut a rounded furrow and return the displaced volume for airborne particles. */
    public float sweep(float from, float to, float radius, float strength, float width) {
        if (width <= 0) return 0;
        float removed = 0;
        float left = Math.min(from, to), right = Math.max(from, to);
        for (int i = 0; i < SAMPLES; i++) {
            float x = width * i / (SAMPLES - 1);
            float distance = x < left ? left - x : x > right ? x - right : 0;
            float weight = Math.max(0, 1 - distance / Math.max(1, radius));
            float amount = settled[i] * weight * Math.max(0, Math.min(1, strength));
            settled[i] -= amount;
            removed += amount * width / (SAMPLES - 1);
        }
        return removed;
    }

    public void step(float seconds) {
        float dt = Math.max(0, Math.min(.05f, seconds));
        // A small amount of settling rounds sharp peaks without filling a finger's furrow at once.
        for (int i = 0; i < SAMPLES; i++) {
            float a = settled[Math.max(0, i - 1)], b = settled[Math.min(SAMPLES - 1, i + 1)];
            relaxation[i] = settled[i] + (a + b - 2 * settled[i]) * dt * .12f;
        }
        float smoothing = 1 - (float) Math.exp(-dt / .22f);
        for (int i = 0; i < SAMPLES; i++) {
            settled[i] = relaxation[i];
            surface[i] += (settled[i] - surface[i]) * smoothing;
        }
    }

    public void clear() {
        Arrays.fill(surface, 0);
        Arrays.fill(settled, 0);
    }
}
