package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.YopgramUpdater;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.yopgram.YopgramUpdateSheet;

public class UpdateLayoutWrapper extends ViewGroup implements NotificationCenter.NotificationCenterDelegate {
    public static final int HEIGHT = 44;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private View updateLayout;
    private TextView yopgramUpdate;

    public UpdateLayoutWrapper(@NonNull Context context) {
        super(context);
        setClipToPadding(false);
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        updateLayout = child;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.appUpdateAvailable);
        updateYopgramBanner();
    }

    @Override
    protected void onDetachedFromWindow() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.appUpdateAvailable);
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.appUpdateAvailable) updateYopgramBanner();
    }

    private void updateYopgramBanner() {
        // Other build variants supply their own Telegram update layout in this container.
        if (getChildCount() > 0 && yopgramUpdate == null) return;
        if (YopgramUpdater.getAvailableUpdate() != null && yopgramUpdate == null) {
            yopgramUpdate = new TextView(getContext());
            yopgramUpdate.setGravity(Gravity.CENTER);
            yopgramUpdate.setTextSize(15);
            yopgramUpdate.setTextColor(0xffffffff);
            yopgramUpdate.setTypeface(AndroidUtilities.bold());
            yopgramUpdate.setBackground(Theme.getSelectorDrawable(0x40ffffff, false));
            yopgramUpdate.setText(LocaleController.getString(R.string.YopgramInstallUpdate));
            yopgramUpdate.setOnClickListener(v -> YopgramUpdateSheet.show(LaunchActivity.getLastFragment(), YopgramUpdater.getAvailableUpdate()));
            addView(yopgramUpdate);
        }
        if (yopgramUpdate != null) {
            yopgramUpdate.setVisibility(YopgramUpdater.getAvailableUpdate() != null ? VISIBLE : GONE);
            requestLayout();
        }
    }

    public boolean isUpdateLayoutVisible() {
        return updateLayout != null && updateLayout.getVisibility() == VISIBLE;
    }

    private boolean lastUpdateLayoutVisible;

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final boolean layoutVisible = isUpdateLayoutVisible();
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int height = layoutVisible ? (dp(HEIGHT) + getPaddingBottom()) : 0;

        setMeasuredDimension(width, height);

        final int measureSpecW = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY);
        final int measureSpecH = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY);
        for (int a = 0, N = getChildCount(); a < N; a++) {
            final View child = getChildAt(a);
            child.measure(measureSpecW, measureSpecH);
        }

        if (lastUpdateLayoutVisible != layoutVisible) {
            lastUpdateLayoutVisible = layoutVisible;
            ViewCompat.requestApplyInsets(this);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int a = 0, N = getChildCount(); a < N; a++) {
            final View child = getChildAt(a);
            child.layout(0, 0, child.getMeasuredWidth(), child.getMeasuredHeight());
        }
    }

    @Override
    public void setPadding(int left, int top, int right, int bottom) {
        super.setPadding(left, top, right, bottom);
        for (int a = 0, N = getChildCount(); a < N; a++) {
            final View child = getChildAt(a);
            child.setPadding(left, top, right, bottom);
        }
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        final int navigationHeight = getPaddingBottom();
        final float alpha = AndroidUtilities.getNavigationBarThirdButtonsFactor(0.1f, 0.75f, navigationHeight);

        final int backgroundColor = Theme.getColor(Theme.key_featuredStickers_addButton);
        final int navigationColor = ColorUtils.compositeColors(Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhite), alpha), backgroundColor);


        paint.setColor(backgroundColor);
        canvas.drawRect(0, 0, getMeasuredWidth(), getMeasuredHeight() - navigationHeight, paint);

        paint.setColor(navigationColor);
        canvas.drawRect(0, getMeasuredHeight() - navigationHeight, getMeasuredWidth(), getMeasuredHeight(), paint);

        super.dispatchDraw(canvas);
    }
}
