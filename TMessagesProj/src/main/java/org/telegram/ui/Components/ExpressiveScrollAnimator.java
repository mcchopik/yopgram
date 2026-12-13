package org.telegram.ui.Components;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;

import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.YopgramConfig;
import org.telegram.ui.Cells.ChatActionCell;
import org.telegram.ui.Cells.ChatMessageCell;

import java.util.HashMap;

/** Yougram ScrollAppear motion without modifying RecyclerView/item animator properties. */
public final class ExpressiveScrollAnimator {
    private static long systemAnimationCheck;
    private static boolean systemAnimationsEnabled = true;
    private final RecyclerView list;
    private final HashMap<View, Entry> entries = new HashMap<>();

    public ExpressiveScrollAnimator(RecyclerView list) {
        this.list = list;
    }

    public static boolean animationsEnabled(Context context) {
        long now = SystemClock.uptimeMillis();
        if (systemAnimationCheck == 0 || now - systemAnimationCheck > 250) {
            systemAnimationCheck = now;
            systemAnimationsEnabled = (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())
                    && Settings.Global.getFloat(context.getContentResolver(),
                            Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        }
        return YopgramConfig.areScrollAnimationsEnabled() && SharedConfig.animationsEnabled()
                && !LiteMode.isPowerSaverApplied() && systemAnimationsEnabled;
    }

    public void onAttach(View child) {
        onDetach(child);
        // Message bubbles have a separate compositor for grouped backgrounds and reactions.
        if (!(child instanceof ChatMessageCell) && !(child instanceof ChatActionCell)) {
            entries.put(child, new Entry());
        }
    }

    public void onDetach(View child) {
        Entry entry = entries.remove(child);
        if (entry != null) {
            entry.spring.cancel();
        }
    }

    public void clear() {
        for (Entry entry : entries.values()) {
            entry.spring.cancel();
        }
        entries.clear();
    }

    /** Returns a canvas save count; the caller always restores it after drawing the child. */
    public int beforeDraw(Canvas canvas, View child) {
        Entry entry = entries.get(child);
        if (entry == null || entry.seen && !entry.spring.isRunning()) {
            return 0;
        }
        if (!animationsEnabled(list.getContext()) || child.getTranslationX() != 0f
                || child.getTranslationY() != 0f
                || list.getItemAnimator() != null && list.getItemAnimator().isRunning()) {
            entry.spring.cancel();
            entry.progress.setValue(1f);
            entry.seen = true;
            return 0;
        }
        RecyclerView.LayoutManager layout = list.getLayoutManager();
        boolean horizontal = layout != null && layout.canScrollHorizontally() && !layout.canScrollVertically();
        float start = horizontal ? child.getLeft() : child.getTop();
        float end = horizontal ? child.getRight() : child.getBottom();
        float viewport = horizontal ? list.getWidth() : list.getHeight();
        if (end <= 0 || start >= viewport) {
            return 0;
        }
        if (!entry.seen) {
            entry.seen = true;
            if (list.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) {
                entry.direction = (start + end) / 2f < viewport / 2f ? -1f : 1f;
                entry.progress.setValue(0f);
                entry.spring.setStartValue(0f).setStartVelocity(0f);
                entry.spring.animateToFinalPosition(1f);
            }
        }
        float progress = entry.progress.getValue();
        if (progress != 1f) {
            int save = canvas.save();
            float offset = AndroidUtilities.dp(YopgramConfig.ios() ? 16 : 72) * (1f - progress) * entry.direction;
            canvas.translate(horizontal ? offset : 0f, horizontal ? 0f : offset);
            float scale = 1f - (YopgramConfig.ios() ? .025f : .18f) * (1f - progress);
            canvas.scale(scale, scale, child.getX() + child.getWidth() / 2f,
                    child.getY() + child.getHeight() / 2f);
            return save;
        }
        return 0;
    }

    private final class Entry {
        final FloatValueHolder progress = new FloatValueHolder(1f);
        final SpringAnimation spring = new SpringAnimation(progress);
        boolean seen;
        float direction = 1f;

        Entry() {
            boolean ios = YopgramConfig.ios();
            spring.setSpring(new SpringForce(1f).setDampingRatio(ios ? .86f : .62f).setStiffness(ios ? 470f : 300f));
            spring.setMinimumVisibleChange(0.001f);
            spring.addUpdateListener((animation, value, velocity) -> list.invalidate());
        }
    }
}
