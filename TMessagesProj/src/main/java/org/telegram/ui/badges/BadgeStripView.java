package org.telegram.ui.badges;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.badges.Badge;
import org.telegram.messenger.badges.BadgePreferences;
import org.telegram.messenger.badges.BadgesController;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * Optional wrapping strip for a future profile/FrameLayout cell. It owns its children only.
 * bind on every recycled-row bind; clearBinding on recycle. Never replaces Telegram name drawables.
 */
public final class BadgeStripView extends ViewGroup implements NotificationCenter.NotificationCenterDelegate {
    private final Theme.ResourcesProvider resourcesProvider;
    private BadgesController service;
    private int account;
    private long owner;
    private long target;
    private int generation;
    private BadgesController.Cancellable lookup;
    private BadgePreferences.Subscription subscription;
    private boolean observing;
    private List<Badge> badges = Collections.emptyList();
    private final Runnable expire = this::render;
    private AlertDialog details;

    public BadgeStripView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setVisibility(GONE);
    }

    /** UI thread. Accept only a positive Telegram user ID, never a chat or secret-dialog ID. */
    public void bind(BadgesController service, int account, long telegramUserId) {
        clearBinding();
        if (service == null || account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT || telegramUserId <= 0) {
            throw new IllegalArgumentException("Invalid badge binding");
        }
        this.service = service;
        this.account = account;
        owner = UserConfig.getInstance(account).getClientUserId();
        target = telegramUserId;
        if (isAttachedToWindow()) startObserving();
    }

    public void clearBinding() {
        stopObserving();
        service = null;
        target = owner = 0;
    }

    /** Refresh explicitly after the integrator learns an award/revocation changed. */
    public void refresh() {
        if (service != null) service.clearAccountCache(account);
        reload();
    }

    private boolean mayDisplay() {
        return service != null && owner > 0 && UserConfig.getInstance(account).isClientActivated()
                && UserConfig.getInstance(account).getClientUserId() == owner
                && service.isBadgeDisplayEnabled(account);
    }

    private void reload() {
        int token = ++generation;
        if (lookup != null) lookup.cancel();
        lookup = null;
        badges = Collections.emptyList();
        render();
        if (!observing || !mayDisplay()) return;
        lookup = service.lookup(account, target, (result, error) -> {
            if (token != generation || !observing || !mayDisplay()) return;
            lookup = null;
            badges = error == null ? result : Collections.emptyList();
            render();
        });
    }

    private void startObserving() {
        if (service == null || observing) return;
        observing = true;
        subscription = BadgePreferences.observe(account, this::reload);
        NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.appDidLogout);
        reload();
    }

    private void stopObserving() {
        ++generation;
        if (lookup != null) lookup.cancel();
        lookup = null;
        if (subscription != null) subscription.close();
        subscription = null;
        if (observing) NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.appDidLogout);
        observing = false;
        badges = Collections.emptyList();
        render();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startObserving();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopObserving();
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (details != null) details.dismiss();
        stopObserving();
        owner = 0; // A logout permanently invalidates this binding; the next user needs a new bind.
    }

    private void render() {
        removeCallbacks(expire);
        removeAllViews();
        if (details != null) details.dismiss();
        details = null;
        long now = System.currentTimeMillis() / 1000L;
        long nextExpiry = Long.MAX_VALUE;
        ArrayList<Badge> active = new ArrayList<>();
        if (observing && mayDisplay()) {
            for (Badge badge : badges) {
                if (badge.isExpired(now)) continue;
                active.add(badge);
                if (badge.expiresAt != null) nextExpiry = Math.min(nextExpiry, badge.expiresAt);
                TextView chip = new TextView(getContext());
                chip.setText(badge.label); // Plain text: no HTML, links, images or remote drawable IDs.
                chip.setTextSize(13);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setMinHeight(AndroidUtilities.dp(48));
                chip.setPadding(AndroidUtilities.dp(10), AndroidUtilities.dp(4), AndroidUtilities.dp(10), AndroidUtilities.dp(4));
                int color = Color.parseColor(badge.color);
                chip.setTextColor(ColorUtils.calculateLuminance(color) > 0.179 ? Color.BLACK : Color.WHITE);
                GradientDrawable background = new GradientDrawable();
                background.setColor(color);
                background.setCornerRadius(AndroidUtilities.dp(12));
                chip.setBackground(background);
                chip.setContentDescription(description(badge));
                chip.setOnClickListener(view -> {
                    if (!mayDisplay() || badge.isExpired(System.currentTimeMillis() / 1000L)) return;
                    details = new AlertDialog.Builder(getContext(), resourcesProvider).setTitle(badge.label)
                            .setMessage(description(badge))
                            .setPositiveButton(BadgeUiText.existing(R.string.OK, "OK"), null).create();
                    details.show();
                });
                addView(chip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            }
        }
        badges = Collections.unmodifiableList(active);
        setVisibility(active.isEmpty() ? GONE : VISIBLE);
        if (nextExpiry != Long.MAX_VALUE) {
            // Also recheck wall-clock changes without network polling. Expiry is checked on every render.
            long delay = Math.min(60000L, Math.max(1L, nextExpiry * 1000L - System.currentTimeMillis()));
            postDelayed(expire, delay);
        }
    }

    private static String description(Badge badge) {
        String expiry = badge.expiresAt == null ? "No expiry" : "Expires: "
                + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(badge.expiresAt * 1000L));
        return badge.label + ". Awarded by: " + badge.awardedBy + ". " + expiry
                + ". Community badge; this is not Telegram verification.";
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight());
        int width = 0, rowWidth = 0, rowHeight = 0, height = getPaddingTop() + getPaddingBottom();
        int gap = AndroidUtilities.dp(6);
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int childWidth = child.getMeasuredWidth();
            if (rowWidth > 0 && rowWidth + gap + childWidth > available) {
                width = Math.max(width, rowWidth);
                height += rowHeight + gap;
                rowWidth = rowHeight = 0;
            }
            rowWidth += (rowWidth > 0 ? gap : 0) + childWidth;
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
        }
        width = Math.max(width, rowWidth) + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height + rowHeight, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int gap = AndroidUtilities.dp(6), used = 0, y = getPaddingTop(), rowHeight = 0;
        int available = right - left - getPaddingLeft() - getPaddingRight();
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            int width = child.getMeasuredWidth(), height = child.getMeasuredHeight();
            if (used > 0 && used + gap + width > available) {
                y += rowHeight + gap;
                used = rowHeight = 0;
            }
            if (used > 0) used += gap;
            int x = LocaleController.isRTL ? right - left - getPaddingRight() - used - width : getPaddingLeft() + used;
            child.layout(x, y, x + width, y + height);
            used += width;
            rowHeight = Math.max(rowHeight, height);
        }
    }
}
