package org.telegram.ui.Components.yopgram;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Intent;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.YopgramUpdater;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.MediaActionDrawable;
import org.telegram.ui.Components.RadialProgress2;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.io.File;

/** Telegram's update presentation components, backed by the validated Yopgram release source. */
public final class YopgramUpdateSheet extends BottomSheet {
    private final BaseFragment fragment;
    private final YopgramUpdater.Update update;
    private final TextView status;
    private final ButtonWithCounterView action;
    private final RadialProgress2 radial;
    private final TextView progressView;
    private Thread worker;
    private File apk;
    private boolean handedToInstaller;
    private boolean closed;

    public static void show(BaseFragment fragment, YopgramUpdater.Update update) {
        if (fragment != null && fragment.getParentActivity() != null && update != null) {
            fragment.showDialog(new YopgramUpdateSheet(fragment, update));
        }
    }

    private YopgramUpdateSheet(BaseFragment fragment, YopgramUpdater.Update update) {
        super(fragment.getParentActivity(), false, fragment.getResourceProvider());
        this.fragment = fragment;
        this.update = update;
        setTitle(getString(R.string.YopgramUpdates), true);
        LinearLayout content = new LinearLayout(getContext());
        content.setPadding(dp(24), 0, dp(24), dp(16));
        content.setOrientation(LinearLayout.VERTICAL);

        TextView version = text(16, Theme.key_dialogTextBlack);
        version.setText(LocaleController.formatString(R.string.AppUpdateVersionAndSize,
                update.versionName, AndroidUtilities.formatFileSize(update.size)));
        content.addView(version, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 12));

        status = text(14, Theme.key_dialogTextGray3);
        status.setText(getString(R.string.YopgramInstalledVersion) + ": " + YopgramUpdater.installedVersion());
        content.addView(status, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 0, 0, 12));

        progressView = new TextView(getContext()) {
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                radial.setProgressRect((getWidth() - dp(36)) / 2, dp(6), (getWidth() + dp(36)) / 2, dp(42));
                radial.draw(canvas);
            }
        };
        radial = new RadialProgress2(progressView, fragment.getResourceProvider());
        radial.setColors(Theme.getColor(Theme.key_featuredStickers_addButton), Theme.getColor(Theme.key_featuredStickers_addButton),
                Theme.getColor(Theme.key_featuredStickers_buttonText), Theme.getColor(Theme.key_featuredStickers_buttonText));
        radial.setIcon(MediaActionDrawable.ICON_DOWNLOAD, false, false);
        content.addView(progressView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        action = new ButtonWithCounterView(getContext(), fragment.getResourceProvider());
        action.setText(getString(R.string.AppUpdateDownloadNow), false);
        action.setOnClickListener(v -> {
            if (worker == null) {
                if (apk != null) install();
                else download();
            }
        });
        content.addView(action, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 12, 0, 0));
        ButtonWithCounterView cancel = new ButtonWithCounterView(getContext(), false, fragment.getResourceProvider());
        cancel.setText(getString(R.string.Cancel), false);
        cancel.setOnClickListener(v -> dismiss());
        content.addView(cancel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        setCustomView(content);
    }

    private TextView text(int size, int key) {
        TextView view = new TextView(getContext());
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        view.setGravity(Gravity.CENTER);
        ThemeBind.textColor(view, key, fragment.getResourceProvider());
        return view;
    }

    private void download() {
        action.setEnabled(false);
        action.setLoading(true);
        radial.setIcon(MediaActionDrawable.ICON_CANCEL, false, true);
        worker = new Thread(() -> {
            try {
                File downloaded = YopgramUpdater.download(update, percent -> AndroidUtilities.runOnUIThread(() -> {
                    if (closed) return;
                    status.setText(LocaleController.formatString(R.string.AppUpdateDownloading, percent));
                    radial.setProgress(percent / 100f, true);
                    progressView.invalidate();
                }));
                AndroidUtilities.runOnUIThread(() -> {
                    if (closed) {
                        downloaded.delete();
                        return;
                    }
                    worker = null;
                    apk = downloaded;
                    action.setLoading(false);
                    action.setEnabled(true);
                    action.setText(getString(R.string.YopgramInstallUpdate), true);
                    status.setText(getString(R.string.YopgramInstallUpdate));
                    radial.setIcon(MediaActionDrawable.ICON_UPDATE, false, true);
                });
            } catch (Exception error) {
                AndroidUtilities.runOnUIThread(() -> {
                    if (closed) return;
                    worker = null;
                    action.setLoading(false);
                    action.setEnabled(true);
                    status.setText(getString(error instanceof YopgramUpdater.UpdateException
                            ? ((YopgramUpdater.UpdateException) error).messageId : R.string.YopgramUpdateFailed));
                    radial.setIcon(MediaActionDrawable.ICON_DOWNLOAD, false, true);
                });
            }
        }, "yopgram-update-sheet");
        worker.start();
    }

    private void install() {
        if (fragment.getParentActivity() == null || apk == null || !apk.isFile()) return;
        if (Build.VERSION.SDK_INT >= 26 && !getContext().getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(getContext(), fragment.getResourceProvider())
                    .setTitle(getString(R.string.YopgramInstallUpdate))
                    .setMessage(getString(R.string.YopgramUpdateInstallPermission))
                    .setPositiveButton(getString(R.string.Settings), (dialog, which) -> {
                        try {
                            getContext().startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getContext().getPackageName())));
                        } catch (Exception error) {
                            status.setText(getString(R.string.YopgramUpdateFailed));
                        }
                    }).setNegativeButton(getString(R.string.Cancel), null).show();
            return;
        }
        try {
            AndroidUtilities.openForView(apk, "yopgram.apk", "application/vnd.android.package-archive",
                    fragment.getParentActivity(), fragment.getResourceProvider(), false);
            // The package installer reads through FileProvider after this sheet closes.
            handedToInstaller = true;
        } catch (Exception error) {
            status.setText(getString(R.string.YopgramUpdateFailed));
        }
    }

    @Override
    public void dismiss() {
        closed = true;
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        if (apk != null) {
            if (!handedToInstaller) apk.delete();
            apk = null;
        }
        super.dismiss();
    }
}
