package org.telegram.ui.badges.integration;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.badges.Badge;
import org.telegram.messenger.badges.BadgeMembership;
import org.telegram.messenger.badges.BadgesController;
import org.telegram.messenger.badges.integration.BadgesSession;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.SimpleTextView;
import org.telegram.ui.Components.BulletinFactory;

import java.util.Collections;
import java.util.List;

/** Binds a client badge to the profile name, independently of the profile's recycled rows. */
public final class ProfileBadgeBinding implements View.OnAttachStateChangeListener {
    private final BaseFragment fragment;
    private final SimpleTextView title;
    private final Runnable expire = this::render;
    private final Runnable refresh = this::load;
    private BadgesController service;
    private BadgesController.Cancellable lookup;
    private List<Badge> badges = Collections.emptyList();
    private Drawable verification;
    private InlineBadge drawable;
    private int account = -1, generation;
    private long owner, target;
    private boolean tracking;

    public ProfileBadgeBinding(BaseFragment fragment, SimpleTextView title) {
        this.fragment = fragment;
        this.title = title;
        title.addOnAttachStateChangeListener(this);
        title.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                tracking = drawable != null && drawable.badgeBounds.contains((int) event.getX(), (int) event.getY());
                if (tracking) view.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (tracking && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                tracking = drawable != null && drawable.badgeBounds.contains((int) event.getX(), (int) event.getY());
            } else if (tracking && event.getActionMasked() == MotionEvent.ACTION_UP) {
                tracking = false;
                view.getParent().requestDisallowInterceptTouchEvent(false);
                if (isCurrent()) {
                    BulletinFactory.of(fragment).createSimpleBulletin(drawable.check,
                            LocaleController.getString(drawable.creator ? R.string.YopgramBadgeDeveloper : R.string.YopgramBadgeDefaultDetails)).show();
                }
                return true;
            } else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                tracking = false;
            }
            return tracking;
        });
    }

    public void bind(int account, long userId, Drawable verification) {
        long owner = UserConfig.getInstance(account).getClientUserId();
        boolean changed = this.account != account || target != userId || this.owner != owner;
        this.verification = verification;
        if (changed) {
            cancel();
            this.account = account;
            this.owner = owner;
            target = userId;
            badges = Collections.emptyList();
            service = null;
        }
        render();
        if (title.isAttachedToWindow() && service == null) load();
    }

    private boolean isCurrent() {
        return account >= 0 && target > 0 && owner > 0 && account == UserConfig.selectedAccount
                && UserConfig.getInstance(account).isClientActivated()
                && UserConfig.getInstance(account).getClientUserId() == owner;
    }

    private void load() {
        title.removeCallbacks(refresh);
        Activity activity = fragment.getParentActivity();
        if (!isCurrent() || activity == null || !title.isAttachedToWindow() || lookup != null) return;
        service = BadgesSession.get(activity, account);
        if (service == null) return;
        int token = ++generation;
        lookup = service.lookup(account, target, (result, error) -> {
            if (token != generation || !isCurrent() || !BadgesSession.isCurrent(service, account, owner)) return;
            lookup = null;
            badges = error == null ? result : Collections.emptyList();
            render();
            title.postDelayed(refresh, error == null && badges.isEmpty() ? 16000L : 61000L);
        });
    }

    private void render() {
        title.removeCallbacks(expire);
        long now = System.currentTimeMillis() / 1000L, next = Long.MAX_VALUE;
        BadgeMembership.Status status = BadgeMembership.evaluate(isCurrent() ? owner : 0, target, badges, now);
        boolean member = status != BadgeMembership.Status.NONE;
        boolean creator = status == BadgeMembership.Status.CREATOR;
        if (isCurrent()) {
            for (Badge badge : badges) {
                if (badge.isExpired(now) || !("creator".equals(badge.id) || "yopgram".equals(badge.id))) continue;
                if (badge.expiresAt != null) next = Math.min(next, badge.expiresAt);
            }
        }
        // The same confirmed membership is displayed on self and other profiles.
        drawable = member ? new InlineBadge(title.getContext().getDrawable(R.drawable.yopgram_badge_check).mutate(), verification, creator) : null;
        title.setRightDrawable2(drawable == null ? verification : drawable);
        if (next != Long.MAX_VALUE) title.postDelayed(expire, Math.min(60000L, Math.max(1L, next * 1000L - System.currentTimeMillis())));
    }

    public String getDescription() {
        return drawable == null ? null : LocaleController.getString(drawable.creator ? R.string.YopgramBadgeDeveloper : R.string.YopgramBadge);
    }

    private void cancel() {
        ++generation;
        if (lookup != null) lookup.cancel();
        lookup = null;
        title.removeCallbacks(expire);
        title.removeCallbacks(refresh);
    }

    public void close() {
        cancel();
        title.removeOnAttachStateChangeListener(this);
        title.setOnTouchListener(null);
        badges = Collections.emptyList();
        service = null;
    }

    @Override public void onViewAttachedToWindow(View view) { load(); render(); }
    @Override public void onViewDetachedFromWindow(View view) { cancel(); service = null; badges = Collections.emptyList(); }

    private static final class InlineBadge extends Drawable implements Drawable.Callback {
        final Drawable check, verification;
        final boolean creator;
        final Rect badgeBounds = new Rect();
        final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
        InlineBadge(Drawable check, Drawable verification, boolean creator) {
            this.check = check;
            this.verification = verification;
            this.creator = creator;
            check.setCallback(this);
            if (verification != null) verification.setCallback(this);
            star.setColor(0xFFFFD15A);
            star.setTextSize(AndroidUtilities.dp(9));
            star.setTypeface(AndroidUtilities.bold());
        }
        @Override public int getIntrinsicWidth() { return AndroidUtilities.dp(22) + (verification == null ? 0 : verification.getIntrinsicWidth() + AndroidUtilities.dp(3)); }
        @Override public int getIntrinsicHeight() { return Math.max(AndroidUtilities.dp(22), verification == null ? 0 : verification.getIntrinsicHeight()); }
        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            int size = AndroidUtilities.dp(20);
            int x = b.right - size, y = b.centerY() - size / 2;
            if (verification != null) {
                int h = verification.getIntrinsicHeight(), w = verification.getIntrinsicWidth();
                verification.setBounds(b.left, b.centerY() - h / 2, b.left + w, b.centerY() + h / 2);
                verification.draw(canvas);
            }
            check.setBounds(x, y, x + size, y + size);
            check.draw(canvas);
            badgeBounds.set(x - AndroidUtilities.dp(2), y - AndroidUtilities.dp(4), x + size + AndroidUtilities.dp(2), y + size + AndroidUtilities.dp(4));
            if (creator) canvas.drawText("★", x + size - AndroidUtilities.dp(7), y + AndroidUtilities.dp(7), star);
        }
        @Override public void setAlpha(int alpha) { check.setAlpha(alpha); if (verification != null) verification.setAlpha(alpha); star.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public void invalidateDrawable(Drawable who) { invalidateSelf(); }
        @Override public void scheduleDrawable(Drawable who, Runnable what, long when) { scheduleSelf(what, when); }
        @Override public void unscheduleDrawable(Drawable who, Runnable what) { unscheduleSelf(what); }
    }
}
