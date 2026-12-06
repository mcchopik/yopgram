package org.telegram.ui.Cells;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import androidx.core.graphics.ColorUtils;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.ExpressiveScrollAnimator;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.DialogsActivity;

/**
 * Yougram-inspired Material 3 Expressive list surface, using Telegram's recycled Canvas rows.
 * See docs/chat-list-design.md for the reference and motion/performance decisions.
 */
public class ExpressiveDialogCell extends DialogCell {
    private final Paint surfacePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF surfaceRect = new RectF();
    private final Path surfacePath = new Path();
    private final float[] radii = new float[8];
    private final FloatValueHolder round = new FloatValueHolder(0f);
    private final SpringAnimation roundSpring = new SpringAnimation(round);
    private boolean first;
    private boolean last;
    private boolean pinned;
    private boolean checked;
    private boolean opened;
    private boolean archive;
    private long boundDialogId;
    private float pathWidth = -1;
    private float pathHeight = -1;
    private float pathRound = -1;

    public ExpressiveDialogCell(DialogsActivity fragment, Context context, int account) {
        super(fragment, context, true, false, account, null);
        roundSpring.setSpring(new SpringForce(0f).setDampingRatio(0.8f).setStiffness(600f));
        roundSpring.setMinimumVisibleChange(0.001f);
        roundSpring.addUpdateListener((animation, value, velocity) -> invalidate());
    }

    public void setListShape(long dialogId, boolean first, boolean last, boolean pinned, boolean archive) {
        if (boundDialogId != dialogId) {
            roundSpring.cancel();
            round.setValue(0f);
            boundDialogId = dialogId;
        }
        this.first = first;
        this.last = last;
        this.pinned = pinned;
        this.archive = archive;
        pathWidth = -1;
        invalidate();
    }

    private boolean motionEnabled() {
        return ExpressiveScrollAnimator.animationsEnabled(getContext());
    }

    private void updateRound(boolean animated) {
        float target = isPressed() || checked || opened ? 1f : 0f;
        if (animated && isAttachedToWindow() && motionEnabled()) {
            roundSpring.animateToFinalPosition(target);
        } else {
            roundSpring.cancel();
            round.setValue(target);
            invalidate();
        }
    }

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        if (roundSpring != null) {
            updateRound(true);
        }
    }

    @Override
    public void setChecked(boolean checked, boolean animated) {
        this.checked = checked;
        super.setChecked(checked, animated && motionEnabled());
        updateRound(animated);
    }

    @Override
    public void setDialogSelected(boolean selected) {
        opened = selected;
        super.setDialogSelected(selected);
        updateRound(true);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateRound(false);
    }

    @Override
    protected void onDetachedFromWindow() {
        roundSpring.cancel();
        round.setValue(0f);
        super.onDetachedFromWindow();
    }

    @Override
    protected boolean usesExpressiveSurface() {
        return true;
    }

    @Override
    public void draw(Canvas canvas) {
        // Keep Telegram's swipe reveal and tablet transition geometry intact.
        if (getTranslationX() != 0 || collapsed) {
            super.draw(canvas);
            return;
        }
        final int save = canvas.save();
        float rounding = Math.max(0f, Math.min(1f, round.getValue()));
        if (pathWidth != getWidth() || pathHeight != getHeight() || pathRound != rounding) {
            float top = AndroidUtilities.dp(first || archive ? 28 : 8);
            float bottom = AndroidUtilities.dp(last || archive ? 28 : 8);
            float max = (getHeight() - AndroidUtilities.dp(2)) / 2f;
            top += (max - top) * rounding;
            bottom += (max - bottom) * rounding;
            radii[0] = radii[1] = radii[2] = radii[3] = top;
            radii[4] = radii[5] = radii[6] = radii[7] = bottom;
            surfaceRect.set(0, AndroidUtilities.dp(1), getWidth(), getHeight() - AndroidUtilities.dp(1));
            surfacePath.rewind();
            surfacePath.addRoundRect(surfaceRect, radii, Path.Direction.CW);
            pathWidth = getWidth();
            pathHeight = getHeight();
            pathRound = rounding;
        }
        canvas.clipPath(surfacePath);
        int base = Theme.getColor(Theme.key_windowBackgroundWhite);
        int accent = Theme.getColor(Theme.key_chats_actionBackground);
        float tint = checked || opened ? 0.20f : pinned ? 0.12f : 0.035f;
        surfacePaint.setColor(ColorUtils.blendARGB(base, accent, tint));
        canvas.drawPaint(surfacePaint);
        // No offscreen alpha layer, blur, shader, or per-frame object allocation.
        super.draw(canvas);
        canvas.restoreToCount(save);
    }
}
