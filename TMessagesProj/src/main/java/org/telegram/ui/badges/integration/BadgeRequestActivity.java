package org.telegram.ui.badges.integration;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.badges.BadgeRequestOption;
import org.telegram.messenger.badges.BadgesController;
import org.telegram.messenger.badges.integration.BadgesSession;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

/** Localized settings surface. Only the positive confirmation action may submit a request. */
public final class BadgeRequestActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {
    private final BadgesController badges;
    private long owner;
    private String selectedBadgeId;
    private String selectedLabel;
    private Button send;
    private RadioGroup choices;
    private TextView status;
    private AlertDialog confirmation;
    private BadgesController.Cancellable request;
    private boolean submitting;
    private boolean received;
    private boolean invalidated;
    private boolean destroyed;

    public BadgeRequestActivity(BadgesController badges, int account) {
        if (badges == null || account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            throw new IllegalArgumentException("A badge service and valid account are required");
        }
        this.badges = badges;
        setCurrentAccount(account);
    }

    @Override
    public boolean onFragmentCreate() {
        owner = UserConfig.getInstance(currentAccount).getClientUserId();
        if (!sameAccount() || !super.onFragmentCreate()) return false;
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.appDidLogout);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.mainUserInfoChanged);
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.activeAccountChanged);
        return true;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(getString(R.string.YopgramBadges));
        actionBar.setAllowOverlayTitle(true);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) { if (id == -1) finishFragment(); }
        });
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, getResourceProvider()));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(16), AndroidUtilities.dp(20), AndroidUtilities.dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        content.addView(text(context, getString(R.string.YopgramBadgeRequest), 20));
        content.addView(text(context, getString(R.string.YopgramBadgeRequestInfo), 15));
        content.addView(text(context, getString(R.string.YopgramBadgeDisplayInfo), 14));
        choices = new RadioGroup(context);
        choices.setOrientation(LinearLayout.VERTICAL);
        for (BadgeRequestOption option : badges.getAvailableBadges()) {
            RadioButton choice = new RadioButton(context);
            choice.setId(View.generateViewId());
            choice.setText(option.label);
            choice.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()));
            choice.setMinHeight(AndroidUtilities.dp(48));
            choice.setTag(option);
            choices.addView(choice, new RadioGroup.LayoutParams(-1, -2));
        }
        choices.setOnCheckedChangeListener((group, checkedId) -> {
            View checked = group.findViewById(checkedId);
            selectedBadgeId = selectedLabel = null;
            if (checked != null && checked.getTag() instanceof BadgeRequestOption) {
                BadgeRequestOption option = (BadgeRequestOption) checked.getTag();
                selectedBadgeId = option.id;
                selectedLabel = option.label;
            }
            updateControls();
        });
        content.addView(choices, new LinearLayout.LayoutParams(-1, -2));
        status = text(context, badges.getAvailableBadges().isEmpty() ? getString(R.string.YopgramBadgeSelect) : "", 14);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);
        send = new Button(context);
        send.setText(getString(R.string.Send));
        send.setMinHeight(AndroidUtilities.dp(48));
        send.setOnClickListener(view -> confirmRequest());
        content.addView(send, new LinearLayout.LayoutParams(-1, -2));
        fragmentView = scroll;
        updateControls();
        return fragmentView;
    }

    private TextView text(Context context, String value, int size) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, getResourceProvider()));
        view.setPadding(0, AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12));
        return view;
    }

    private boolean sameAccount() {
        return !invalidated && BadgesSession.isCurrent(badges, currentAccount, owner);
    }

    private void updateControls() {
        if (send == null) return;
        boolean enabled = sameAccount() && !submitting && !received && !destroyed;
        send.setEnabled(enabled && selectedBadgeId != null);
        for (int index = 0; index < choices.getChildCount(); index++) choices.getChildAt(index).setEnabled(enabled);
    }

    private void confirmRequest() {
        if (!sameAccount() || destroyed || submitting || received || selectedBadgeId == null
                || confirmation != null || getParentActivity() == null) return;
        final String badgeId = selectedBadgeId;
        confirmation = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(LocaleController.formatString(R.string.YopgramBadgeRequestTitle, selectedLabel))
                .setMessage(LocaleController.formatString(R.string.YopgramBadgeConfirm,
                        Long.toString(owner), selectedLabel, BadgesSession.ORIGIN))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Send), (dialog, which) -> {
                    if (!sameAccount() || destroyed || submitting || received) return;
                    submitting = true;
                    status.setText(getString(R.string.Loading));
                    updateControls();
                    request = badges.submitRequestForCurrentAccount(currentAccount, badgeId, (receipt, error) -> {
                        if (destroyed) return;
                        if (!sameAccount()) {
                            invalidateAccount();
                            return;
                        }
                        request = null;
                        submitting = false;
                        received = receipt != null;
                        status.setText(error == null ? getString(R.string.YopgramBadgeReceived) : BadgeUiText.error(error));
                        updateControls();
                    });
                }).create();
        showDialog(confirmation, dialog -> confirmation = null);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.appDidLogout || !sameAccount()) invalidateAccount();
    }

    private void invalidateAccount() {
        invalidated = true;
        if (confirmation != null) confirmation.dismiss();
        if (request != null) request.cancel();
        request = null;
        submitting = false;
        if (status != null) status.setText(getString(R.string.YopgramBadgeAccountChanged));
        updateControls();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!sameAccount()) invalidateAccount();
    }

    @Override
    public void onPause() {
        if (confirmation != null) confirmation.dismiss();
        super.onPause();
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        if (request != null) request.cancel();
        if (confirmation != null) confirmation.dismiss();
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.appDidLogout);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.mainUserInfoChanged);
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.updateInterfaces);
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.activeAccountChanged);
        super.onFragmentDestroy();
    }
}
