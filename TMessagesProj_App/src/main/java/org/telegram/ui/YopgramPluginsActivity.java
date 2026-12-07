/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.plugins.YopgramPluginController;
import org.telegram.messenger.plugins.YopgramPluginController.Entry;
import org.telegram.messenger.plugins.YopgramPluginController.Snapshot;
import org.telegram.messenger.plugins.YopgramPluginController.Type;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.List;

/** Telegram-styled manager for Extera-compatible Python .plugin files. */
public final class YopgramPluginsActivity extends Activity {
    private static final int IMPORT_PLUGIN = 7104;
    private static final int TYPE_ACTION = 1;
    private static final int TYPE_INFO = 2;
    private static final int TYPE_HEADER = 3;
    private static final int TYPE_PLUGIN = 4;
    private static final int TYPE_UNINSTALL = 5;

    private YopgramPluginController controller;
    private RecyclerListView listView;
    private PluginAdapter adapter;
    private final List<Entry> plugins = new ArrayList<>();
    private String statusText;
    private boolean busy;
    private boolean accountReady;
    private int account = -1;
    private int pickerAccount = -1;
    private Uri pendingImport;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ApplicationLoader.postInitApplication();
        controller = YopgramPluginController.commands();
        pickerAccount = state == null ? UserConfig.selectedAccount : state.getInt("pickerAccount", -1);
        String pendingUri = state == null ? null : state.getString("pendingImport");
        pendingImport = pendingUri == null ? pluginUri(getIntent()) : Uri.parse(pendingUri);
        statusText = LocaleController.getString(R.string.YopgramPluginsLoading);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        ActionBar actionBar = new ActionBar(this);
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(LocaleController.getString(R.string.YopgramPlugins));
        actionBar.setBackgroundColor(Theme.getColor(Theme.key_actionBarDefault));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finish();
                }
            }
        });
        root.addView(actionBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ActionBar.getCurrentActionBarHeight()));

        listView = new RecyclerListView(this);
        listView.setLayoutManager(new LinearLayoutManager(this));
        listView.setVerticalScrollBarEnabled(false);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        adapter = new PluginAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> onRowClicked(position));
        FrameLayout.LayoutParams listParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        listParams.topMargin = ActionBar.getCurrentActionBarHeight();
        root.addView(listView, listParams);
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy) {
            refresh();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        state.putInt("pickerAccount", pickerAccount);
        if (pendingImport != null) state.putString("pendingImport", pendingImport.toString());
        super.onSaveInstanceState(state);
    }

    private static Uri pluginUri(Intent intent) {
        Uri uri = intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) ? intent.getData() : null;
        String path = uri == null ? null : uri.getLastPathSegment();
        return path != null && path.toLowerCase(java.util.Locale.ROOT).endsWith(".plugin") ? uri : null;
    }

    private void onRowClicked(int position) {
        if (busy || position < 0 || position >= adapter.rows.size()) {
            return;
        }
        Row row = adapter.rows.get(position);
        switch (row.kind) {
            case ACTION_INSTALL:
                openPluginPicker();
                break;
            case ACTION_REFRESH:
                refresh();
                break;
            case PLUGIN:
                if (row.plugin.enabled) {
                    controller.setExteraEnabled(account, row.plugin.id, false, this::completed);
                    setBusy(true, LocaleController.getString(R.string.YopgramPluginsWorking));
                } else {
                    confirmEnable(row.plugin);
                }
                break;
            case UNINSTALL:
                confirmUninstall(row.plugin);
                break;
            default:
                break;
        }
    }

    private void openPluginPicker() {
        pickerAccount = account;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, IMPORT_PLUGIN);
        } catch (ActivityNotFoundException error) {
            showError(LocaleController.getString(R.string.YopgramPluginsNoPicker));
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == IMPORT_PLUGIN && resultCode == RESULT_OK && data != null && data.getData() != null) {
            if (controller == null) {
                showError(LocaleController.getString(R.string.YopgramPluginsUnavailable));
                return;
            }
            setBusy(true, LocaleController.getString(R.string.YopgramPluginsImporting));
            controller.importPlugin(pickerAccount, data.getData(), this::completed);
        }
    }

    private void refresh() {
        account = UserConfig.selectedAccount;
        controller = YopgramPluginController.commands();
        if (controller == null) {
            plugins.clear();
            accountReady = false;
            setStatus(LocaleController.getString(R.string.YopgramPluginsUnavailable));
            return;
        }
        if (!UserConfig.isValidAccount(account) || !UserConfig.getInstance(account).isClientActivated()) {
            plugins.clear();
            accountReady = false;
            setStatus(LocaleController.getString(R.string.YopgramPluginsSignIn));
            return;
        }
        accountReady = true;
        setBusy(true, LocaleController.getString(R.string.YopgramPluginsLoading));
        controller.listExtera(account, this::completed);
    }

    private void completed(Snapshot snapshot, String error) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        busy = false;
        if (error != null) {
            setStatus(error);
            showError(error);
            return;
        }
        if (snapshot == null || snapshot.account != UserConfig.selectedAccount) {
            plugins.clear();
            setStatus(LocaleController.getString(R.string.YopgramPluginsAccountChanged));
            return;
        }
        account = snapshot.account;
        accountReady = true;
        if (pendingImport != null) {
            Uri uri = pendingImport;
            pendingImport = null;
            setBusy(true, LocaleController.getString(R.string.YopgramPluginsImporting));
            controller.importPlugin(account, uri, this::completed);
            return;
        }
        plugins.clear();
        for (Entry plugin : snapshot.plugins) {
            if (plugin.type == Type.EXTERA) {
                plugins.add(plugin);
            }
        }
        statusText = LocaleController.formatString(R.string.YopgramPluginsCount,
                account + 1, plugins.size());
        if (snapshot.exteraError != null) {
            statusText += "\n" + snapshot.exteraError;
        }
        adapter.rebuild();
    }

    private void confirmEnable(Entry plugin) {
        new AlertDialog.Builder(this)
                .setTitle(LocaleController.formatString(R.string.YopgramPluginsEnableTitle, plugin.name))
                .setMessage(LocaleController.getString(R.string.YopgramPluginsWarning))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.YopgramPluginsEnable), (dialog, which) -> {
                    setBusy(true, LocaleController.getString(R.string.YopgramPluginsWorking));
                    controller.setExteraEnabled(account, plugin.id, true, this::completed);
                }).show();
    }

    private void confirmUninstall(Entry plugin) {
        new AlertDialog.Builder(this)
                .setTitle(LocaleController.formatString(R.string.YopgramPluginsUninstallTitle, plugin.name))
                .setMessage(LocaleController.getString(R.string.YopgramPluginsUninstallInfo))
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .setPositiveButton(LocaleController.getString(R.string.YopgramPluginsUninstall), (dialog, which) -> {
                    setBusy(true, LocaleController.getString(R.string.YopgramPluginsWorking));
                    controller.uninstallExtera(account, plugin.id, this::completed);
                }).show();
    }

    private void setBusy(boolean value, String message) {
        busy = value;
        statusText = message;
        adapter.rebuild();
    }

    private void setStatus(String message) {
        busy = false;
        statusText = message;
        adapter.rebuild();
    }

    private void showError(String message) {
        new AlertDialog.Builder(this)
                .setTitle(LocaleController.getString(R.string.YopgramPlugins))
                .setMessage(message)
                .setPositiveButton(LocaleController.getString(R.string.OK), null)
                .show();
    }

    private static final int ACTION_INSTALL = 1;
    private static final int ACTION_REFRESH = 2;
    private static final int PLUGIN = 3;
    private static final int UNINSTALL = 4;
    private static final int INFO_WARNING = 5;
    private static final int INFO_STATUS = 6;
    private static final int INFO_EMPTY = 7;
    private static final int HEADER = 8;

    private static final class Row {
        final int kind;
        final Entry plugin;
        Row(int kind, Entry plugin) {
            this.kind = kind;
            this.plugin = plugin;
        }
    }

    private final class PluginAdapter extends RecyclerListView.SelectionAdapter {
        private final List<Row> rows = new ArrayList<>();

        void rebuild() {
            rows.clear();
            rows.add(new Row(ACTION_INSTALL, null));
            rows.add(new Row(ACTION_REFRESH, null));
            rows.add(new Row(INFO_WARNING, null));
            rows.add(new Row(INFO_STATUS, null));
            if (!plugins.isEmpty()) {
                rows.add(new Row(HEADER, null));
                for (Entry plugin : plugins) {
                    rows.add(new Row(PLUGIN, plugin));
                    if (!plugin.description.isEmpty()) {
                        rows.add(new Row(INFO_PLUGIN, plugin));
                    }
                    if (plugin.error != null) {
                        rows.add(new Row(INFO_ERROR, plugin));
                    }
                    rows.add(new Row(UNINSTALL, plugin));
                }
            } else if (!busy && accountReady) {
                rows.add(new Row(INFO_EMPTY, null));
            }
            notifyDataSetChanged();
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            int position = holder.getAdapterPosition();
            if (position < 0 || position >= rows.size() || busy) {
                return false;
            }
            int kind = rows.get(position).kind;
            return kind == ACTION_INSTALL || kind == ACTION_REFRESH || kind == PLUGIN || kind == UNINSTALL;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view;
            if (viewType == TYPE_ACTION || viewType == TYPE_UNINSTALL) {
                view = new TextSettingsCell(YopgramPluginsActivity.this);
            } else if (viewType == TYPE_PLUGIN) {
                view = new TextCheckCell(YopgramPluginsActivity.this);
            } else if (viewType == TYPE_HEADER) {
                view = new HeaderCell(YopgramPluginsActivity.this);
            } else {
                view = new TextInfoPrivacyCell(YopgramPluginsActivity.this);
            }
            view.setLayoutParams(new RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            Row row = rows.get(position);
            switch (row.kind) {
                case ACTION_INSTALL: {
                    TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                    cell.setText(LocaleController.getString(R.string.YopgramPluginsInstall), true);
                    cell.setEnabled(!busy);
                    break;
                }
                case ACTION_REFRESH: {
                    TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                    cell.setText(LocaleController.getString(R.string.YopgramPluginsRefresh), true);
                    cell.setEnabled(!busy);
                    break;
                }
                case INFO_WARNING:
                    ((TextInfoPrivacyCell) holder.itemView).setText(LocaleController.getString(R.string.YopgramPluginsWarning));
                    break;
                case INFO_STATUS:
                    ((TextInfoPrivacyCell) holder.itemView).setText(statusText);
                    break;
                case HEADER:
                    ((HeaderCell) holder.itemView).setText(LocaleController.getString(R.string.YopgramPluginsInstalled));
                    break;
                case PLUGIN: {
                    TextCheckCell cell = (TextCheckCell) holder.itemView;
                    cell.setTextAndValueAndCheck(row.plugin.name,
                            row.plugin.version + " · " + LocaleController.getString(R.string.YopgramPluginsExtera),
                            row.plugin.enabled, false, true);
                    cell.setEnabled(!busy);
                    break;
                }
                case INFO_PLUGIN:
                    ((TextInfoPrivacyCell) holder.itemView).setText(row.plugin.description);
                    break;
                case INFO_ERROR:
                    ((TextInfoPrivacyCell) holder.itemView).setText(
                            LocaleController.formatString(R.string.YopgramPluginsRuntimeError, row.plugin.error));
                    break;
                case UNINSTALL: {
                    TextSettingsCell cell = (TextSettingsCell) holder.itemView;
                    cell.setText(LocaleController.getString(R.string.YopgramPluginsUninstall), false);
                    cell.setEnabled(!busy);
                    break;
                }
                case INFO_EMPTY:
                    ((TextInfoPrivacyCell) holder.itemView).setText(LocaleController.getString(R.string.YopgramPluginsEmpty));
                    break;
                default:
                    break;
            }
        }

        @Override
        public int getItemViewType(int position) {
            switch (rows.get(position).kind) {
                case ACTION_INSTALL:
                case ACTION_REFRESH:
                    return TYPE_ACTION;
                case PLUGIN:
                    return TYPE_PLUGIN;
                case HEADER:
                    return TYPE_HEADER;
                case UNINSTALL:
                    return TYPE_UNINSTALL;
                default:
                    return TYPE_INFO;
            }
        }
    }

    private static final int INFO_PLUGIN = 9;
    private static final int INFO_ERROR = 10;

}
