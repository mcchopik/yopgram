package org.telegram.ui.Components.yopgram;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

/** Small, repeatable canvas preview for checking the navigation/list spring settings on-device. */
public final class IosAnimationPreviewSheet {
    private IosAnimationPreviewSheet() {}

    public static void show(BaseFragment fragment) {
        Context context = fragment == null ? null : fragment.getParentActivity();
        if (context == null) return;
        BottomSheet sheet = new BottomSheet(context, false);
        sheet.setTitle(context.getString(R.string.YopgramAnimationTest));
        Preview preview = new Preview(context);
        preview.setContentDescription(context.getString(R.string.YopgramAnimationTestInfo));
        preview.setOnClickListener(view -> preview.play());
        sheet.setCustomView(preview);
        fragment.showDialog(sheet);
    }

    private static final class Preview extends View {
        private final FloatValueHolder value = new FloatValueHolder(1f);
        private final SpringAnimation spring = new SpringAnimation(value);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final String[] names = {"Mira", "Artem", "Telegram"};

        Preview(Context context) {
            super(context);
            setWillNotDraw(false);
            setMinimumHeight(AndroidUtilities.dp(330));
            spring.setSpring(new SpringForce(1f)
                    .setStiffness(IosStyle.ROUTE_STIFFNESS)
                    .setDampingRatio(.85f));
            spring.setMinimumVisibleChange(.001f);
            spring.addUpdateListener((animation, v, velocity) -> invalidate());
        }

        void play() {
            spring.cancel();
            value.setValue(0f);
            spring.animateToFinalPosition(1f);
            performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            final float p = Math.max(0f, Math.min(1.12f, value.getValue()));
            final float eased = IosStyle.ENTER.getInterpolation(Math.min(1f, p));
            final float pad = AndroidUtilities.dp(16);
            final float width = Math.min(getWidth() - pad * 2, AndroidUtilities.dp(390));
            final float left = (getWidth() - width) * .5f;
            final int base = Theme.getColor(Theme.key_windowBackgroundWhite);
            final int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
            final int secondary = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
            final int accent = Theme.getColor(Theme.key_actionBarDefault);

            paint.setColor(Theme.multAlpha(text, .035f));
            rect.set(left, pad, left + width, getHeight() - pad * 2);
            canvas.drawRoundRect(rect, AndroidUtilities.dp(26), AndroidUtilities.dp(26), paint);

            canvas.save();
            canvas.translate(0, (1f - eased) * AndroidUtilities.dp(30));
            canvas.scale(.94f + .06f * eased, .94f + .06f * eased, getWidth() * .5f, getHeight() * .5f);
            for (int i = 0; i < 3; i++) {
                final float y = pad + AndroidUtilities.dp(30 + i * 66);
                final float x = left + AndroidUtilities.dp(18);
                paint.setColor(Theme.multAlpha(accent, .18f));
                canvas.drawCircle(x + AndroidUtilities.dp(19), y + AndroidUtilities.dp(19), AndroidUtilities.dp(19), paint);
                paint.setColor(Theme.multAlpha(text, .80f));
                rect.set(x + AndroidUtilities.dp(52), y + AndroidUtilities.dp(3), x + AndroidUtilities.dp(139), y + AndroidUtilities.dp(10));
                canvas.drawRoundRect(rect, AndroidUtilities.dp(4), AndroidUtilities.dp(4), paint);
                paint.setColor(Theme.multAlpha(secondary, .58f));
                rect.set(x + AndroidUtilities.dp(52), y + AndroidUtilities.dp(18), x + AndroidUtilities.dp(222), y + AndroidUtilities.dp(24));
                canvas.drawRoundRect(rect, AndroidUtilities.dp(3), AndroidUtilities.dp(3), paint);
                paint.setColor(Theme.multAlpha(text, .55f));
                paint.setTextSize(AndroidUtilities.dp(11));
                canvas.drawText(names[i], x + AndroidUtilities.dp(52), y + AndroidUtilities.dp(48), paint);
                if (i < 2) {
                    paint.setColor(Theme.multAlpha(text, .10f));
                    canvas.drawRect(x + AndroidUtilities.dp(52), y + AndroidUtilities.dp(61), left + width - AndroidUtilities.dp(16), y + AndroidUtilities.dp(62), paint);
                }
            }

            final float tabY = getHeight() - pad - AndroidUtilities.dp(54);
            paint.setColor(Theme.multAlpha(base, .94f));
            rect.set(left + AndroidUtilities.dp(18), tabY, left + width - AndroidUtilities.dp(18), tabY + AndroidUtilities.dp(48));
            canvas.drawRoundRect(rect, AndroidUtilities.dp(24), AndroidUtilities.dp(24), paint);
            paint.setColor(Theme.multAlpha(accent, .17f));
            final float cell = (rect.width() - AndroidUtilities.dp(12)) / 4f;
            final float indicatorX = left + AndroidUtilities.dp(24) + cell * (1f + .34f * eased);
            rect.set(indicatorX, tabY + AndroidUtilities.dp(6), indicatorX + cell, tabY + AndroidUtilities.dp(42));
            canvas.drawRoundRect(rect, AndroidUtilities.dp(19), AndroidUtilities.dp(19), paint);
            paint.setColor(accent);
            canvas.drawCircle(rect.centerX(), rect.centerY(), AndroidUtilities.dp(5), paint);
            canvas.restore();

            paint.setColor(secondary);
            paint.setTextSize(AndroidUtilities.dp(13));
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(getContext().getString(R.string.YopgramAnimationTestInfo), getWidth() * .5f,
                    getHeight() - AndroidUtilities.dp(4), paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }

        @Override
        protected void onDetachedFromWindow() {
            spring.cancel();
            super.onDetachedFromWindow();
        }
    }
}
