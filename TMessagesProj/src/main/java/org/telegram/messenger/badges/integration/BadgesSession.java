package org.telegram.messenger.badges.integration;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Looper;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.badges.BadgeRequestOption;
import org.telegram.messenger.badges.BadgesController;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** UI-thread owner of the one lazily constructed, selected-identity badge client. */
public final class BadgesSession implements NotificationCenter.NotificationCenterDelegate,
        Application.ActivityLifecycleCallbacks {
    public static final String ORIGIN = "https://yopgram-badges.mcchopik.workers.dev";
    private static BadgesSession instance;

    private final Application application;
    private final int account;
    private final long owner;
    private final BadgesController controller;
    private final Set<Activity> activities = Collections.newSetFromMap(new WeakHashMap<>());

    private BadgesSession(Activity host, int account, long owner) {
        application = host.getApplication();
        this.account = account;
        this.owner = owner;
        // Deliberate, limited request catalog: no staff, verification, or administrative badges.
        // These are request choices, never claims that an award is available or has been granted.
        controller = new BadgesController(ORIGIN, Arrays.asList(
                new BadgeRequestOption("supporter", LocaleController.getString(R.string.YopgramBadgeSupporter)),
                new BadgeRequestOption("helper", LocaleController.getString(R.string.YopgramBadgeHelper)),
                new BadgeRequestOption("translator", LocaleController.getString(R.string.YopgramBadgeTranslator)),
                new BadgeRequestOption("tester", LocaleController.getString(R.string.YopgramBadgeTester))));
        activities.add(host); // The host may have been created before callbacks were registered.
        application.registerActivityLifecycleCallbacks(this);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.activeAccountChanged);
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.addObserver(this, NotificationCenter.appDidLogout);
        center.addObserver(this, NotificationCenter.mainUserInfoChanged);
        center.addObserver(this, NotificationCenter.updateInterfaces);
    }

    /** Does no HTTP work. An inactive, unloaded, or unselected account never creates a client. */
    public static BadgesController get(Activity host, int account) {
        requireUiThread();
        long owner = selectedOwner(account);
        if (instance != null && selectedOwner(instance.account) != instance.owner) closeShared();
        if (host == null || host.isFinishing() || host.isDestroyed() || owner == 0
                || ApplicationLoader.applicationContext == null) return null;
        if (instance == null) instance = new BadgesSession(host, account, owner);
        instance.activities.add(host);
        return instance.controller;
    }

    /** Checks retained bindings without constructing a client or starting a lookup. */
    public static boolean isCurrent(BadgesController controller, int account, long owner) {
        requireUiThread();
        if (instance != null && selectedOwner(instance.account) != instance.owner) closeShared();
        return instance != null && instance.controller == controller && instance.account == account
                && instance.owner == owner && owner > 0;
    }

    public static void closeShared() {
        requireUiThread();
        BadgesSession previous = instance;
        instance = null;
        if (previous == null) return;
        previous.controller.close();
        NotificationCenter.getGlobalInstance().removeObserver(previous, NotificationCenter.activeAccountChanged);
        NotificationCenter center = NotificationCenter.getInstance(previous.account);
        center.removeObserver(previous, NotificationCenter.appDidLogout);
        center.removeObserver(previous, NotificationCenter.mainUserInfoChanged);
        center.removeObserver(previous, NotificationCenter.updateInterfaces);
        previous.application.unregisterActivityLifecycleCallbacks(previous);
        previous.activities.clear();
    }

    private static long selectedOwner(int account) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT || account != UserConfig.selectedAccount) return 0;
        UserConfig config = UserConfig.getInstance(account);
        long id = config.getClientUserId();
        return config.isConfigLoaded() && config.isClientActivated() && id > 0 && id <= 4503599627370495L ? id : 0;
    }

    private static void requireUiThread() {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Use the UI thread");
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.appDidLogout || selectedOwner(this.account) != owner) closeShared();
    }

    private void checkIdentity(Activity activity) {
        if (selectedOwner(account) != owner) {
            closeShared();
        } else {
            activities.add(activity);
        }
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) { checkIdentity(activity); }
    @Override public void onActivityStarted(Activity activity) { checkIdentity(activity); }
    @Override public void onActivityResumed(Activity activity) { checkIdentity(activity); }
    @Override public void onActivityPaused(Activity activity) { }
    @Override public void onActivityStopped(Activity activity) { }
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }

    @Override
    public void onActivityDestroyed(Activity activity) {
        activities.remove(activity);
        // A configuration recreation retains the session; finishing the last host ends it.
        // Process death reclaims the private cache and executors with the rest of the process.
        if (activities.isEmpty() && !activity.isChangingConfigurations()) closeShared();
    }
}
