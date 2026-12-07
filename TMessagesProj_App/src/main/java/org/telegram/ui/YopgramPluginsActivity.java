/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.plugins.YopgramPluginController;
import org.telegram.messenger.plugins.YopgramPluginController.Entry;
import org.telegram.messenger.plugins.YopgramPluginController.Snapshot;
import org.telegram.messenger.plugins.YopgramPluginController.Type;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Basic standalone manager, opened by YopgramPluginController.createActivityIntent(context). */
public final class YopgramPluginsActivity extends Activity {
    private static final int IMPORT_PLUGIN = 7104;
    private static final String WARNING = "Plugins run inside Yopgram with the app's privileges. "
            + "They are not sandboxed and can access account data, crash or freeze the app. "
            + "Enable only plugins you trust. Yougram capability choices control host APIs; "
            + "they do not restrict arbitrary plugin code.";

    private YopgramPluginController controller;
    private LinearLayout rows;
    private TextView status;
    private Button importButton, refreshButton;
    private final List<Button> actions = new ArrayList<>();
    private boolean busy;
    private int account, pickerAccount;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ApplicationLoader.postInitApplication();
        controller = YopgramPluginController.commands();
        pickerAccount = state == null ? UserConfig.selectedAccount : state.getInt("pickerAccount");

        LinearLayout page = column();
        page.setPadding(dp(20), dp(20), dp(20), dp(20));
        page.addView(button("Back", this::finish));
        TextView title = text("Plugins", 24);
        page.addView(title);
        page.addView(text(WARNING, 15));
        page.addView(text("Native .ygplugin installations belong to the selected account. "
                + "Python .plugin installations are shared across accounts. "
                + "Telegram send APIs and automatic outgoing interception are unavailable.", 14));
        importButton = button("Import .plugin or .ygplugin", () -> {
            pickerAccount = account;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                startActivityForResult(intent, IMPORT_PLUGIN);
            } catch (android.content.ActivityNotFoundException error) {
                showError("No document picker is available");
            }
        });
        page.addView(importButton);
        refreshButton = button("Refresh", this::refresh);
        page.addView(refreshButton);
        status = text("Starting plugin host…", 14);
        page.addView(status);
        rows = column();
        page.addView(rows);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!busy) {
            refresh();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("pickerAccount", pickerAccount);
        super.onSaveInstanceState(state);
    }

    private void refresh() {
        account = UserConfig.selectedAccount;
        controller = YopgramPluginController.commands();
        if (controller == null || !UserConfig.isValidAccount(account)) {
            rows.removeAllViews();
            actions.clear();
            status.setText(controller == null ? "The plugin host is not ready" : "Sign in to manage plugins");
            importButton.setEnabled(false);
            return;
        }
        setBusy(true);
        controller.list(account, this::completed);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == IMPORT_PLUGIN && resultCode == RESULT_OK && data != null && data.getData() != null) {
            if (controller == null) {
                showError("The plugin host is not ready");
                return;
            }
            setBusy(true);
            status.setText("Importing and validating; imported plugins start disabled…");
            controller.importPlugin(pickerAccount, data.getData(), this::completed);
        }
    }

    private void completed(Snapshot snapshot, String error) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        setBusy(false);
        if (error != null) {
            status.setText(error);
            showError(error);
            return;
        }
        account = snapshot.account;
        rows.removeAllViews();
        actions.clear();
        String errors = (snapshot.yougramError == null ? "" : "\nYougram: " + snapshot.yougramError)
                + (snapshot.exteraError == null ? "" : "\nPython: " + snapshot.exteraError);
        status.setText("Account " + (account + 1) + " · " + snapshot.plugins.size() + " plugins" + errors);
        if (snapshot.plugins.isEmpty()) {
            rows.addView(text("No plugins installed. Import a trusted plugin to begin.", 16));
        }
        for (Entry plugin : snapshot.plugins) {
            LinearLayout row = column();
            row.setPadding(0, dp(18), 0, dp(10));
            row.addView(text(plugin.name + " · " + plugin.version, 18));
            row.addView(text(plugin.id + " · " + (plugin.type == Type.YOUGRAM ? "Yougram / native" : "Extera / Python")
                    + " · " + (plugin.enabled ? "Enabled" : "Disabled"), 14));
            if (!plugin.description.isEmpty()) {
                row.addView(text(plugin.description, 14));
            }
            if (plugin.error != null) {
                row.addView(text("Runtime error: " + plugin.error, 14));
            }
            int rowAccount = snapshot.account;
            Button toggle = button(plugin.enabled ? "Disable" : "Enable", () -> {
                if (plugin.enabled) {
                    setBusy(true);
                    controller.setEnabled(rowAccount, plugin.type, plugin.id, false, plugin.grants, this::completed);
                } else {
                    confirmEnable(rowAccount, plugin);
                }
            });
            actions.add(toggle);
            row.addView(toggle);
            Button uninstall = button("Uninstall", () -> new AlertDialog.Builder(this)
                    .setTitle("Uninstall " + plugin.name + "?")
                    .setMessage("This removes the plugin and its private settings and storage. "
                            + "Unloading waits for any running plugin callback.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Uninstall", (dialog, which) -> {
                        setBusy(true);
                        controller.uninstall(rowAccount, plugin.type, plugin.id, this::completed);
                    }).show());
            actions.add(uninstall);
            row.addView(uninstall);
            rows.addView(row);
        }
    }

    private void confirmEnable(int rowAccount, Entry plugin) {
        LinearLayout choices = column();
        choices.setPadding(dp(20), dp(8), dp(20), dp(8));
        choices.addView(text(WARNING, 15));
        Set<String> grants = new LinkedHashSet<>(plugin.grants);
        if (plugin.type == Type.YOUGRAM) {
            choices.addView(text("Choose declared Yougram host capabilities:", 16));
            if (plugin.permissions.isEmpty()) {
                choices.addView(text("This manifest declares no host capabilities.", 14));
            }
            for (String permission : plugin.permissions) {
                CheckBox box = new CheckBox(this);
                box.setText(permissionLabel(permission));
                box.setChecked(grants.contains(permission));
                box.setOnCheckedChangeListener((button, checked) -> {
                    if (checked) { grants.add(permission); } else { grants.remove(permission); }
                });
                choices.addView(box);
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(choices);
        new AlertDialog.Builder(this).setTitle("Enable " + plugin.name + "?")
                .setView(scroll).setNegativeButton("Cancel", null)
                .setPositiveButton("Enable trusted plugin", (dialog, which) -> {
                    setBusy(true);
                    controller.setEnabled(rowAccount, plugin.type, plugin.id, true, grants, this::completed);
                }).show();
    }

    private static String permissionLabel(String permission) {
        switch (permission) {
            case "chat.read": return "chat.read — receive message snapshots";
            case "hooks": return "hooks — register commands and evaluate hooks; automatic outgoing interception is unavailable";
            case "ui": return "ui — toasts and action registration; chat menus are unavailable";
            case "ipc": return "ipc — communicate with enabled plugins in this account";
            default: return permission + " — host API unsupported";
        }
    }

    private void setBusy(boolean value) {
        busy = value;
        importButton.setEnabled(!value);
        refreshButton.setEnabled(!value);
        for (Button button : actions) {
            button.setEnabled(!value);
        }
        if (value) {
            status.setText("Working in the background…");
        }
    }

    private void showError(String message) {
        new AlertDialog.Builder(this).setTitle("Plugins").setMessage(message)
                .setPositiveButton("OK", null).show();
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setPadding(0, dp(6), 0, dp(6));
        return view;
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
