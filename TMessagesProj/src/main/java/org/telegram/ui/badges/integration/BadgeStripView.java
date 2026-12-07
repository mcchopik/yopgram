package org.telegram.ui.badges.integration;

import android.app.Activity;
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
import org.telegram.messenger.badges.integration.BadgesSession;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/** Independently measured, localized profile row. No network work runs during measurement/drawing. */
public final class BadgeStripView extends ViewGroup implements NotificationCenter.NotificationCenterDelegate {
    private final Theme.ResourcesProvider resourcesProvider;
    private WeakReference<Activity> host = new WeakReference<>(null);
    private BadgesController service;
    private int account = -1;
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
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Bind only the resolved TLRPC.User.id, including self/bots; never a chat or encoded dialog ID. */
    public void bind(Activity activity, int account, long telegramUserId) {
        long identity = account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT
                ? UserConfig.getInstance(account).getClientUserId() : 0;
        if (this.account == account && target == telegramUserId && owner == identity && host.get() == activity
                && (!observing || BadgesSession.isCurrent(service, account, owner))) return;
        clearBinding();
        if (activity == null || identity == 0 || telegramUserId <= 0 || telegramUserId > 4503599627370495L) return;
        host = new WeakReference<>(activity);
        this.account = account;
        owner = identity;
        target = telegramUserId;
        if (isAttachedToWindow()) startObserving();
    }

    public void clearBinding() {
        stopObserving();
        host.clear();
        service = null;
        account = -1;
        target = owner = 0;
    }

    private boolean mayDisplay() {
        return observing && service != null && BadgesSession.isCurrent(service, account, owner)
                && BadgePreferences.isBadgeDisplayEnabled(account);
    }

    private void reload() {
        int token = ++generation;
        if (lookup != null) lookup.cancel();
        lookup = null;
        badges = Collections.emptyList();
        render();
        if (!mayDisplay()) return;
        lookup = service.lookup(account, target, (result, error) -> {
            if (token != generation || !mayDisplay()) return;
            lookup = null;
            badges = error == null ? result : Collections.emptyList();
            render();
        });
    }

    private void startObserving() {
        if (observing || account < 0 || owner == 0 || target == 0) return;
        if (UserConfig.getInstance(account).getClientUserId() != owner) {
            clearBinding();
            return;
        }
        service = BadgesSession.get(host.get(), account);
        if (service == null) return;
        observing = true;
        subscription = BadgePreferences.observe(account, this::reload);
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.addObserver(this, NotificationCenter.appDidLogout);
        center.addObserver(this, NotificationCenter.mainUserInfoChanged);
        center.addObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.activeAccountChanged);
        reload();
    }

    private void stopObserving() {
        ++generation;
        if (lookup != null) lookup.cancel();
        lookup = null;
        if (subscription != null) subscription.close();
        subscription = null;
        if (observing) {
            NotificationCenter center = NotificationCenter.getInstance(account);
            center.removeObserver(this, NotificationCenter.appDidLogout);
            center.removeObserver(this, NotificationCenter.mainUserInfoChanged);
            center.removeObserver(this, NotificationCenter.updateInterfaces);
            NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.activeAccountChanged);
        }
        observing = false;
        badges = Collections.emptyList();
        render();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); startObserving(); }
    @Override protected void onDetachedFromWindow() { stopObserving(); super.onDetachedFromWindow(); }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.appDidLogout || !BadgesSession.isCurrent(service, this.account, owner)) clearBinding();
    }

    private void render() {
        removeCallbacks(expire);
        removeAllViews();
        if (details != null) details.dismiss();
        details = null;
        long now = System.currentTimeMillis() / 1000L;
        long nextExpiry = Long.MAX_VALUE;
        ArrayList<Badge> active = new ArrayList<>();
        if (mayDisplay()) {
            for (Badge badge : badges) {
                if (badge.isExpired(now)) continue;
                active.add(badge);
                if (badge.expiresAt != null) nextExpiry = Math.min(nextExpiry, badge.expiresAt);
                TextView chip = new TextView(getContext());
                chip.setText(badge.label);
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
                    Activity activity = host.get();
                    if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
                    if (details != null) details.dismiss();
                    details = new AlertDialog.Builder(activity, resourcesProvider).setTitle(badge.label)
                            .setMessage(description(badge)).setPositiveButton(LocaleController.getString(R.string.OK), null).create();
                    details.show();
                });
                addView(chip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            }
        }
        badges = Collections.unmodifiableList(active);
        int vertical = active.isEmpty() ? 0 : AndroidUtilities.dp(8);
        setPadding(AndroidUtilities.dp(18), vertical, AndroidUtilities.dp(18), vertical);
        // Keep the RecyclerView item attached with zero height when empty, so it can still bind/load.
        requestLayout();
        if (nextExpiry != Long.MAX_VALUE) {
            postDelayed(expire, Math.min(60000L, Math.max(1L, nextExpiry * 1000L - System.currentTimeMillis())));
        }
    }

    private static String description(Badge badge) {
        String expiry = badge.expiresAt == null ? LocaleController.getString(R.string.YopgramBadgeNoExpiry)
                : LocaleController.formatString(R.string.YopgramBadgeExpires,
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(badge.expiresAt * 1000L)));
        return LocaleController.formatString(R.string.YopgramBadgeDetails, badge.label, badge.awardedBy, expiry);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int available = Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight());
        int rowWidth = 0, rowHeight = 0, height = getPaddingTop() + getPaddingBottom();
        int gap = AndroidUtilities.dp(6);
        for (int index = 0; index < getChildCount(); index++) {
            View child = getChildAt(index);
            child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int width = child.getMeasuredWidth();
            if (rowWidth > 0 && rowWidth + gap + width > available) {
                height += rowHeight + gap;
                rowWidth = rowHeight = 0;
            }
            rowWidth += (rowWidth > 0 ? gap : 0) + width;
            rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(height + rowHeight, heightMeasureSpec));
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
