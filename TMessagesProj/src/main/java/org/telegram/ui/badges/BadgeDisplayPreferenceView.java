package org.telegram.ui.badges;

import android.content.Context;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.badges.BadgePreferences;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;

/** Standalone local display control. Add it only to a deliberately chosen future surface. */
public final class BadgeDisplayPreferenceView extends TextCheckCell implements NotificationCenter.NotificationCenterDelegate {
    private final int account;
    private final long owner;
    private BadgePreferences.Subscription subscription;
    private boolean loggedOut;

    public BadgeDisplayPreferenceView(Context context, int account, Theme.ResourcesProvider resourcesProvider) {
        super(context, resourcesProvider);
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) throw new IllegalArgumentException("Invalid account");
        this.account = account;
        owner = UserConfig.getInstance(account).getClientUserId();
        setTextAndValueAndCheck("Show badges", "Show public badges on this device for this account. "
                + "Turning this off does not hide your public badges from other people or apps.",
                BadgePreferences.isBadgeDisplayEnabled(account), true, false);
        setOnClickListener(view -> {
            if (sameOwner()) BadgePreferences.setBadgeDisplayEnabled(account, !BadgePreferences.isBadgeDisplayEnabled(account));
        });
        refresh();
    }

    private boolean sameOwner() {
        return !loggedOut && owner > 0 && UserConfig.getInstance(account).isClientActivated()
                && UserConfig.getInstance(account).getClientUserId() == owner;
    }

    private void refresh() {
        setEnabled(sameOwner());
        setChecked(BadgePreferences.isBadgeDisplayEnabled(account));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        subscription = BadgePreferences.observe(account, this::refresh);
        NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.appDidLogout);
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (subscription != null) subscription.close();
        subscription = null;
        NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.appDidLogout);
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        loggedOut = true;
        refresh();
    }
}
