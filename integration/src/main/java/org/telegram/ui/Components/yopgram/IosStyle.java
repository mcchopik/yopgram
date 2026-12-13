package org.telegram.ui.Components.yopgram;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import org.telegram.messenger.YopgramConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ExpressiveScrollAnimator;

import static org.telegram.messenger.AndroidUtilities.dpf2;
import static org.telegram.messenger.YopgramConfig.Option;

/** Shared presentation policy. Theme files and the user's exteraGram preferences stay independent. */
public final class IosStyle {
    private IosStyle() {}

    // Telegram-iOS, Display/NavigationTransitionSpring and NavigationTransitionCoordinator.
    // AndroidX SpringForce uses unit mass and angular frequency squared.
    public static final float ROUTE_STIFFNESS = (float) Math.pow(2 * Math.PI / 0.30, 2);
    public static final Interpolator ENTER = new PathInterpolator(.18f, .85f, .26f, 1f);
    public static final Interpolator EXIT = new PathInterpolator(.32f, 0f, .65f, 1f);

    public static boolean enabled() { return YopgramConfig.ios(); }
    public static boolean profile() { return enabled() && YopgramConfig.isEnabled(Option.IOS_PROFILE); }
    public static boolean calls() { return enabled() && YopgramConfig.isEnabled(Option.IOS_CALLS); }
    public static boolean menus() { return enabled() && YopgramConfig.isEnabled(Option.SMOOTH_MENUS); }

    public static int holdDuration() {
        int setting = YopgramConfig.getMenuHold();
        return setting == 0 ? android.view.ViewConfiguration.getLongPressTimeout() : 150 + setting * 150;
    }

    public static int darkColor(int key, int original) {
        if (key == Theme.key_windowBackgroundGray) return 0xff000000;
        if (key == Theme.key_windowBackgroundWhite || key == Theme.key_actionBarDefault
                || key == Theme.key_dialogBackground) return 0xff1c1c1e;
        if (key == Theme.key_windowBackgroundWhiteBlueText || key == Theme.key_actionBarDefaultIcon
                || key == Theme.key_chats_unreadCounter || key == Theme.key_chats_actionBackground
                || key == Theme.key_featuredStickers_addButton) return 0xff0a84ff;
        if (key == Theme.key_chats_message || key == Theme.key_chats_date
                || key == Theme.key_windowBackgroundWhiteGrayText) return 0xff98989f;
        if (key == Theme.key_divider) return 0xff38383a;
        if (key == Theme.key_listSelector) return 0x3d787880;
        return original;
    }

    public static int lightColor(int key, int original) {
        if (key == Theme.key_windowBackgroundGray) return 0xfff2f2f7;
        if (key == Theme.key_windowBackgroundWhiteBlackText || key == Theme.key_chats_name
                || key == Theme.key_actionBarDefaultTitle) return Color.BLACK;
        if (key == Theme.key_windowBackgroundWhiteBlueText || key == Theme.key_actionBarDefaultIcon
                || key == Theme.key_chats_unreadCounter || key == Theme.key_chats_actionBackground
                || key == Theme.key_featuredStickers_addButton) return 0xff007aff;
        if (key == Theme.key_chats_message || key == Theme.key_chats_date
                || key == Theme.key_windowBackgroundWhiteGrayText) return 0xff73737a;
        if (key == Theme.key_chat_outBubble) return 0xffdcf8c6;
        if (key == Theme.key_chat_outBubbleSelected) return 0xffc0e7b2;
        if (key == Theme.key_divider) return 0x453c3c43;
        if (key == Theme.key_listSelector) return 0x1f787880;
        return original;
    }

    /** A moving specular highlight on top of the host's live glass. Observe touches without consuming them. */
    public static final class Touch {
        private Paint paint;
        private Matrix matrix;
        private long down, up;
        private float x, y;

        public void observe(View view, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                down = up = 0;
                if (!enabled() || !YopgramConfig.isEnabled(Option.GLASS_TOUCH)
                        || !ExpressiveScrollAnimator.animationsEnabled(view.getContext())) return;
                down = event.getEventTime();
            }
            if (down == 0 || up != 0) return;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                up = event.getEventTime();
            } else {
                x = event.getX();
                y = event.getY();
            }
            view.postInvalidateOnAnimation();
        }

        public void draw(View view, Canvas canvas) {
            if (down == 0) return;
            long now = SystemClock.uptimeMillis();
            if (up == 0 && now - down > 1500) up = down + 1500;
            float fade = up == 0 ? 1 : 1 - (now - up) / 240f;
            if (fade <= 0) { down = 0; return; }
            if (paint == null) {
                paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setShader(new RadialGradient(0, 0, 1, 0xffffffff, 0x00ffffff, Shader.TileMode.CLAMP));
                matrix = new Matrix();
            }
            float t = ENTER.getInterpolation(Math.min(1, (now - down) / 200f));
            float radius = dpf2(22 + 18 * t + 12 * (1 - fade));
            matrix.setScale(radius, radius);
            matrix.postTranslate(x, y);
            paint.getShader().setLocalMatrix(matrix);
            paint.setAlpha(Math.round(fade * t * (Theme.isCurrentThemeDark() ? 64 : 115)));
            canvas.drawCircle(x, y, radius, paint);
            if (t < 1 || up != 0) view.postInvalidateOnAnimation();
            else view.postInvalidateDelayed(1500 - (now - down) + 1);
        }
    }
}
