package org.telegram.ui;

import android.content.Context;
import android.view.View;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.YopgramConfig;
import org.telegram.messenger.YopgramUpdateService;
import org.telegram.messenger.YopgramUpdater;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;
import org.telegram.ui.Components.YopgramSnow;
import org.telegram.ui.Components.yopgram.YopgramUpdateSheet;

import java.util.ArrayList;

/** Yopgram-only preferences. Shared functions use exteraGram's existing screens and preferences. */
public final class YopgramSettingsActivity extends UniversalFragment {
    private final boolean openUpdates;
    private boolean destroyed;
    private boolean checking;
    private Thread checkThread;
    private final Runnable progressRefresh = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            updateRows();
            if (YopgramUpdateService.isDownloading()) AndroidUtilities.runOnUIThread(this, 500);
        }
    };

    public YopgramSettingsActivity() { this(false); }
    public YopgramSettingsActivity(boolean openUpdates) { this.openUpdates = openUpdates; }

    @Override protected CharSequence getTitle() { return "Yopgram"; }
    @Override protected boolean useSimpleActionBar() { return true; }
    @Override protected org.telegram.ui.Components.RecyclerListView getListViewForSimpleGlass() { return listView; }

    @Override public View createView(Context context) {
        setHasOwnBackground(true);
        View view = super.createView(context);
        if (openUpdates) AndroidUtilities.runOnUIThread(this::showUpdate);
        return view;
    }

    @Override protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader("Yopgram"));
        items.add(UItem.asCheck(1, LocaleController.getString(R.string.YopgramScrollAnimations))
                .setChecked(YopgramConfig.areScrollAnimationsEnabled()));
        items.add(UItem.asCheck(2, LocaleController.getString(R.string.YopgramSnowfall))
                .setChecked(YopgramConfig.isEnabled(YopgramConfig.Option.SNOWFALL)));
        items.add(UItem.asCheck(3, LocaleController.getString(R.string.YopgramSnowDepth))
                .setChecked(YopgramConfig.isEnabled(YopgramConfig.Option.SNOW_DEPTH)));
        items.add(UItem.asCheck(4, LocaleController.getString(R.string.YopgramSnowAccumulation))
                .setChecked(YopgramConfig.isEnabled(YopgramConfig.Option.SNOW_ACCUMULATION)));
        items.add(UItem.asButton(5, LocaleController.getString(R.string.YopgramSnowDensity), Integer.toString(YopgramConfig.getSnowDensity() + 1)));
        items.add(UItem.asButton(6, LocaleController.getString(R.string.YopgramSnowSpeed), Integer.toString(YopgramConfig.getSnowSpeed() + 1)));
        items.add(UItem.asButton(7, LocaleController.getString(R.string.YopgramClearSnow)));
        items.add(UItem.asCheck(14, LocaleController.getString(R.string.YopgramLiveTranscription))
                .setChecked(YopgramConfig.isEnabled(YopgramConfig.Option.LIVE_TRANSCRIPTION)));
        items.add(UItem.asShadow(LocaleController.getString(R.string.YopgramLiveTranscriptionInfo)));
        items.add(UItem.asShadow(null));
        items.add(UItem.asButton(8, "exteraGram", LocaleController.getString(R.string.Preferences)));
        items.add(UItem.asShadow(LocaleController.getString(R.string.YopgramExteraAttribution)));
        items.add(UItem.asButton(9, LocaleController.getString(R.string.YopgramAdditionalFunctions)));
        items.add(UItem.asShadow(null));
        items.add(UItem.asHeader(LocaleController.getString(R.string.YopgramUpdates)));
        items.add(UItem.asButton(10, LocaleController.getString(R.string.YopgramInstalledVersion), YopgramUpdater.installedVersion()));
        items.add(UItem.asButton(11, LocaleController.getString(checking ? R.string.YopgramCheckingUpdates : R.string.YopgramCheckUpdates)));
        items.add(UItem.asButton(12, LocaleController.getString(R.string.YopgramUpdateChannel), YopgramConfig.getUpdateChannel().id)
                .setEnabled(!checking && !YopgramUpdateService.isDownloading()));
        if (YopgramUpdater.getAvailableUpdate() != null || YopgramUpdateService.getUpdate() != null) {
            items.add(UItem.asButton(13, LocaleController.getString(YopgramUpdateService.isDownloading()
                    ? R.string.YopgramDownloadingUpdate : R.string.YopgramInstallUpdate),
                    YopgramUpdateService.isDownloading() ? YopgramUpdateService.getProgress() + "%" : ""));
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.YopgramBackgroundDownloadInfo)));
        items.add(UItem.asHeader(LocaleController.getString(R.string.YopgramAccountsDc)));
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            UserConfig config = UserConfig.getInstance(account);
            if (!config.isClientActivated()) continue;
            items.add(UItem.asButton(100 + account, "ID " + config.getClientUserId(),
                    "DC " + ConnectionsManager.getInstance(account).getCurrentDatacenterId()));
        }
    }

    @Override protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case 1: YopgramConfig.setScrollAnimationsEnabled(!YopgramConfig.areScrollAnimationsEnabled()); break;
            case 2: YopgramConfig.toggle(YopgramConfig.Option.SNOWFALL); break;
            case 3: YopgramConfig.toggle(YopgramConfig.Option.SNOW_DEPTH); break;
            case 4: YopgramConfig.toggle(YopgramConfig.Option.SNOW_ACCUMULATION); break;
            case 5: YopgramConfig.setSnowDensity((YopgramConfig.getSnowDensity() + 1) % 3); break;
            case 6: YopgramConfig.setSnowSpeed((YopgramConfig.getSnowSpeed() + 1) % 3); break;
            case 7: YopgramSnow.clear(); break;
            case 8: presentFragment(new com.exteragram.messenger.preferences.MainPreferencesActivity()); break;
            case 9: presentFragment(new YopgramFunctionsActivity()); break;
            case 11: checkUpdates(); return;
            case 12:
                showDialog(new AlertDialog.Builder(getParentActivity()).setTitle(LocaleController.getString(R.string.YopgramUpdateChannel))
                        .setItems(new CharSequence[]{"Beta", "Release"}, (dialog, which) -> {
                            YopgramConfig.setUpdateChannel(which == 0 ? YopgramConfig.UpdateChannel.BETA : YopgramConfig.UpdateChannel.RELEASE);
                            YopgramUpdater.clearAvailableUpdate();
                            updateRows();
                        }).create());
                break;
            case 13: showUpdate(); break;
            case 14: YopgramConfig.toggle(YopgramConfig.Option.LIVE_TRANSCRIPTION); break;
        }
        YopgramSnow.refresh();
        updateRows();
    }

    private void showUpdate() {
        YopgramUpdater.Update update = YopgramUpdateService.getUpdate();
        if (update == null) update = YopgramUpdater.getAvailableUpdate();
        if (update != null) YopgramUpdateSheet.show(this, update);
        else checkUpdates();
    }

    private void checkUpdates() {
        if (checking || YopgramUpdateService.isDownloading()) return;
        checking = true;
        updateRows();
        checkThread = new Thread(() -> {
            try {
                YopgramUpdater.Update update = YopgramUpdater.check();
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) return;
                    checking = false;
                    updateRows();
                    if (update != null) YopgramUpdateSheet.show(this, update);
                    else Toast.makeText(getContext(), LocaleController.getString(R.string.YourVersionIsLatest), Toast.LENGTH_LONG).show();
                });
            } catch (Exception error) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) return;
                    checking = false;
                    updateRows();
                    Toast.makeText(getContext(), LocaleController.getString(error instanceof YopgramUpdater.UpdateException
                            ? ((YopgramUpdater.UpdateException) error).messageId : R.string.YopgramUpdateFailed), Toast.LENGTH_LONG).show();
                });
            }
        }, "yopgram-update-check");
        checkThread.start();
    }

    private void updateRows() { if (!destroyed && listView != null) listView.adapter.update(false); }
    @Override public void onResume() { super.onResume(); progressRefresh.run(); }
    @Override public void onPause() { AndroidUtilities.cancelRunOnUIThread(progressRefresh); super.onPause(); }
    @Override public void onFragmentDestroy() {
        destroyed = true;
        AndroidUtilities.cancelRunOnUIThread(progressRefresh);
        if (checkThread != null) checkThread.interrupt();
        super.onFragmentDestroy();
    }
    @Override protected boolean onLongClick(UItem item, View view, int position, float x, float y) { return false; }
}
