package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.R;
import org.telegram.messenger.YopgramConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

public class YopgramSettingsActivity extends UniversalFragment {
    private static final int SCROLL_ANIMATIONS = 1;
    private static final int FULL_EFFECTS = 2;
    private static final int DEVICE_NAME = 3;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.YopgramSettings);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.YopgramAppearance)));
        items.add(UItem.asCheck(SCROLL_ANIMATIONS, getString(R.string.YopgramScrollAnimations))
                .setChecked(YopgramConfig.areScrollAnimationsEnabled()));
        items.add(UItem.asShadow(getString(R.string.YopgramScrollAnimationsInfo)));
        items.add(UItem.asCheck(FULL_EFFECTS, getString(R.string.YopgramFullEffects))
                .setChecked(YopgramConfig.isFullEffectsEnabled()));
        items.add(UItem.asShadow(getString(R.string.YopgramFullEffectsInfo)));

        String name = YopgramConfig.getDeviceName();
        items.add(UItem.asButton(DEVICE_NAME, getString(R.string.YopgramDeviceName),
                name.isEmpty() ? YopgramConfig.getSystemDeviceName() : name));
        items.add(UItem.asShadow(getString(R.string.YopgramDeviceNameInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case SCROLL_ANIMATIONS:
                YopgramConfig.setScrollAnimationsEnabled(!YopgramConfig.areScrollAnimationsEnabled());
                listView.adapter.update(true);
                break;
            case FULL_EFFECTS:
                boolean enabled = !YopgramConfig.isFullEffectsEnabled();
                YopgramConfig.setFullEffectsEnabled(enabled);
                if (enabled) {
                    LiteMode.enableFullVisualEffects();
                }
                listView.adapter.update(true);
                showRestartHint();
                break;
            case DEVICE_NAME:
                editDeviceName();
                break;
        }
    }

    private void editDeviceName() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        AlertsCreator.ThemedCursorEditText input = new AlertsCreator.ThemedCursorEditText(context);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)});
        input.setBackground(null);
        ThemeBind.textColor(input, Theme.key_dialogTextBlack);
        ThemeBind.hintTextColor(input, Theme.key_dialogTextHint);
        ThemeBind.lineColors(input, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        input.setHint(YopgramConfig.getSystemDeviceName());
        input.setText(YopgramConfig.getDeviceName());
        input.setSelection(input.length());
        input.setCursorColorKey(Theme.key_dialogTextBlack, null);
        input.setCursorSize(dp(20));
        input.setCursorWidth(1.5f);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48,
                Gravity.TOP | Gravity.LEFT, 24, 8, 24, 8));
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(getString(R.string.YopgramDeviceName))
                .setView(container)
                .setPositiveButton(getString(R.string.Save), (d, which) -> saveDeviceName(input.getText().toString()))
                .setNeutralButton(getString(R.string.Reset), (d, which) -> saveDeviceName(""))
                .setNegativeButton(getString(R.string.Cancel), null)
                .create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            input.requestFocus();
            AndroidUtilities.showKeyboard(input);
        }));
        showDialog(dialog);
    }

    private void saveDeviceName(String name) {
        YopgramConfig.setDeviceName(name);
        listView.adapter.update(true);
        showRestartHint();
    }

    private void showRestartHint() {
        Toast.makeText(getContext(), getString(R.string.YopgramRestartRequired), Toast.LENGTH_LONG).show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
