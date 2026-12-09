package org.telegram.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.YopgramLinks;
import org.telegram.messenger.browser.Browser;
import org.telegram.messenger.plugins.YopgramPluginController;
import org.telegram.messenger.plugins.YopgramPluginController.Entry;
import org.telegram.messenger.plugins.YopgramPluginController.Snapshot;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

import static org.telegram.messenger.LocaleController.getString;

/** Plugin manager uses the same navigation, glass header and grouped cells as app settings. */
public final class YopgramPluginsFragment extends UniversalFragment {
    public static final String OPEN_ACTION = "org.telegram.messenger.YOPGRAM_PLUGINS";
    private static final int PICK_PLUGIN = 7104;
    private static final int INSTALL = 1, REFRESH = 2, MODULES = 3, SOURCE = 4, FIRST_PLUGIN = 1000;
    private final ArrayList<Entry> plugins = new ArrayList<>();
    private String status = getString(R.string.YopgramPluginsLoading);
    private boolean busy, destroyed, showingImport;
    private int pickerAccount = -1, startupRetries;
    private Uri pendingImport;
    private final Runnable retry = this::refresh;

    public YopgramPluginsFragment() { this(null); }
    public YopgramPluginsFragment(Uri uri) {
        super();
        arguments = new Bundle();
        if (uri != null) getArguments().putString("plugin_uri", uri.toString());
    }
    @Override public boolean onFragmentCreate() {
        String uri = getArguments().getString("plugin_uri");
        if (uri != null) pendingImport = Uri.parse(uri);
        return super.onFragmentCreate();
    }
    @Override protected boolean useSimpleActionBar() { return true; }
    @Override protected CharSequence getTitle() { return getString(R.string.YopgramPlugins); }
    @Override protected RecyclerListView getListViewForSimpleGlass() { return listView; }
    @Override public View createView(Context context) {
        setHasOwnBackground(true);
        View view = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return view;
    }
    @Override public void onResume() { super.onResume(); if (!busy) refresh(); }
    @Override public void onFragmentDestroy() {
        destroyed = true;
        AndroidUtilities.cancelRunOnUIThread(retry);
        super.onFragmentDestroy();
    }
    @Override protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asButton(INSTALL, R.drawable.msg_add, getString(R.string.YopgramPluginsInstall)).setEnabled(!busy));
        items.add(UItem.asButton(MODULES, R.drawable.msg_channel, getString(R.string.YopgramModulesChannel)));
        items.add(UItem.asButton(REFRESH, getString(R.string.YopgramPluginsRefresh)).setEnabled(!busy));
        items.add(UItem.asShadow(status));
        if (!plugins.isEmpty()) {
            items.add(UItem.asHeader(getString(R.string.YopgramPluginsInstalled)));
            for (int index = 0; index < plugins.size(); index++) {
                Entry plugin = plugins.get(index);
                items.add(UItem.asCheck(FIRST_PLUGIN + index, plugin.name).setChecked(plugin.enabled).setEnabled(!busy));
                String info = plugin.version;
                if (!plugin.description.isEmpty()) info += "\n" + plugin.description;
                if (plugin.error != null) info += "\n" + plugin.error;
                items.add(UItem.asShadow(info));
            }
        } else if (!busy) items.add(UItem.asShadow(getString(R.string.YopgramPluginsEmpty)));
        items.add(UItem.asButton(SOURCE, getString(R.string.YopgramSourceCode), "exteraGram"));
        items.add(UItem.asShadow(getString(R.string.YopgramExteraAttribution)));
    }
    @Override protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == MODULES) { Browser.openUrl(getContext(), YopgramLinks.MODULES); return; }
        if (item.id == SOURCE) { Browser.openUrl(getContext(), YopgramLinks.EXTERA_SOURCE); return; }
        if (busy) return;
        if (item.id == REFRESH) refresh();
        else if (item.id == INSTALL) {
            pickerAccount = currentAccount;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try { startActivityForResult(intent, PICK_PLUGIN); }
            catch (RuntimeException error) { showError(getString(R.string.YopgramPluginsNoPicker)); }
        } else if (item.id >= FIRST_PLUGIN && item.id - FIRST_PLUGIN < plugins.size()) {
            showPluginMenu(plugins.get(item.id - FIRST_PLUGIN));
        }
    }
    @Override protected boolean onLongClick(UItem item, View view, int position, float x, float y) { return false; }
    @Override public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode == PICK_PLUGIN && resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            if (pickerAccount != UserConfig.selectedAccount || pickerAccount != currentAccount) {
                showError(getString(R.string.YopgramPluginsAccountChanged)); return;
            }
            pendingImport = data.getData();
            getArguments().putString("plugin_uri", pendingImport.toString());
            try { ApplicationLoader.applicationContext.getContentResolver().takePersistableUriPermission(pendingImport, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException ignored) { }
            confirmImport();
        }
    }
    private void refresh() {
        if (destroyed || busy) return;
        YopgramPluginController controller = YopgramPluginController.commands();
        if (controller == null) {
            if (startupRetries++ < 30) AndroidUtilities.runOnUIThread(retry, 200);
            else { status = getString(R.string.YopgramPluginsUnavailable); updateRows(); }
            return;
        }
        busy = true;
        status = getString(R.string.YopgramPluginsLoading);
        updateRows();
        controller.listExtera(currentAccount, this::completed);
    }
    private void completed(Snapshot snapshot, String error) {
        if (destroyed) return;
        busy = false;
        if (error != null) { status = error; updateRows(); showError(error); return; }
        if (snapshot == null || snapshot.account != currentAccount || snapshot.account != UserConfig.selectedAccount) {
            plugins.clear(); status = getString(R.string.YopgramPluginsAccountChanged); updateRows(); return;
        }
        plugins.clear();
        plugins.addAll(snapshot.plugins);
        status = LocaleController.formatString(R.string.YopgramPluginsCount, currentAccount + 1, plugins.size());
        updateRows();
        if (pendingImport != null && !showingImport) confirmImport();
    }
    private void confirmImport() {
        if (pendingImport == null || showingImport || getParentActivity() == null) return;
        Uri uri = pendingImport;
        showingImport = true;
        UtilitiesForImport.name(uri, name -> {
            if (destroyed) return;
            if (name == null || !name.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(plugin|elyx|eaf)(\\.zip)?$")) {
                showingImport = false; pendingImport = null; getArguments().remove("plugin_uri");
                showError(getString(R.string.YopgramPluginsNoPicker)); return;
            }
            AlertDialog dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setTitle(name).setMessage(getString(R.string.YopgramExteraAttribution))
                    .setPositiveButton(getString(R.string.YopgramPluginsInstall), (button, which) -> {
                        if (currentAccount != UserConfig.selectedAccount) { showError(getString(R.string.YopgramPluginsAccountChanged)); return; }
                        busy = true; status = getString(R.string.YopgramPluginsImporting); updateRows();
                        YopgramPluginController.commands().importPlugin(currentAccount, uri, this::completed);
                    }).setNegativeButton(getString(R.string.Cancel), null).create();
            dialog.setOnDismissListener(ignored -> {
                showingImport = false; pendingImport = null; getArguments().remove("plugin_uri");
            });
            showDialog(dialog);
        });
    }
    private void showPluginMenu(Entry plugin) {
        CharSequence[] actions = {getString(plugin.enabled ? R.string.Disable : R.string.Enable),
                getString(R.string.Settings), getString(R.string.YopgramPluginsUninstall)};
        showDialog(new BottomSheet.Builder(getParentActivity(), false, getResourceProvider()).setTitle(plugin.name)
                .setItems(actions, (dialog, index) -> {
                    YopgramPluginController controller = YopgramPluginController.commands();
                    if (controller == null) return;
                    if (index == 0) {
                        busy = true; updateRows(); controller.setExteraEnabled(currentAccount, plugin.id, !plugin.enabled, this::completed);
                    } else if (index == 1) {
                        try { Class.forName("com.exteragram.messenger.plugins.PluginsController")
                                .getMethod("openPluginSettings", String.class).invoke(null, plugin.id); }
                        catch (ReflectiveOperationException error) { showError(getString(R.string.YopgramPluginsUnavailable)); }
                    } else {
                        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                                .setTitle(LocaleController.formatString(R.string.YopgramPluginsUninstallTitle, plugin.name))
                                .setMessage(getString(R.string.YopgramPluginsUninstallInfo))
                                .setNegativeButton(getString(R.string.Cancel), null)
                                .setPositiveButton(getString(R.string.Delete), (button, which) -> {
                                    busy = true; updateRows(); controller.uninstallExtera(currentAccount, plugin.id, this::completed);
                                }).create());
                    }
                }).create());
    }
    private void showError(String error) {
        if (!destroyed && getParentActivity() != null) BulletinFactory.of(this).createSimpleBulletin(R.raw.error, error).show();
    }
    private void updateRows() { if (listView != null && listView.adapter != null) listView.adapter.update(true); }

    private static final class UtilitiesForImport {
        static void name(Uri uri, java.util.function.Consumer<String> callback) {
            org.telegram.messenger.Utilities.globalQueue.postRunnable(() -> {
                String name = "file".equals(uri.getScheme()) ? uri.getLastPathSegment() : null;
                try (Cursor cursor = "content".equals(uri.getScheme()) ? ApplicationLoader.applicationContext.getContentResolver()
                        .query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null) : null) {
                    if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
                } catch (RuntimeException ignored) { }
                String result = name;
                AndroidUtilities.runOnUIThread(() -> callback.accept(result));
            });
        }
    }
}
