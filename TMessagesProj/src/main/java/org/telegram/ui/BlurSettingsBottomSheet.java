package org.telegram.ui;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.BlurPreferences;
import org.telegram.ui.Components.BlurPreset;
import org.telegram.ui.Cells.RadioColorCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

public class BlurSettingsBottomSheet extends BottomSheet {

    BaseFragment fragment;

    public static float saturation = 1f;
    public static float blurRadius = 1f;
    public static float blurAlpha = 1f - Color.alpha(Theme.getColor(Theme.key_chat_BlurAlpha)) / 255f;
    SizeNotifierFrameLayout contentView;


    public static void show(BaseFragment fragment) {
        new BlurSettingsBottomSheet(fragment).show();
    }

    public static String presetName(BlurPreset preset) {
        switch (preset) {
            case NONE: return LocaleController.getString(R.string.None);
            case BASIC: return presetLabel("YopgramBlurBasic", "Basic");
            case CURRENT: return presetLabel("YopgramBlurCurrent", "Current");
            case MAX: return presetLabel("YopgramBlurMax", "Max");
            default: return presetLabel("YopgramBlurFull", "Full");
        }
    }

    private static String presetLabel(String key, String fallback) {
        // Dedicated IDs are reported for the localization owner; no language XML is changed here.
        String translated = LocaleController.getServerString(key);
        return translated == null || translated.startsWith("LOC_ERR") ? fallback : translated;
    }

    public static void showPresets(BaseFragment fragment, Runnable changed) {
        Context context = fragment.getParentActivity();
        if (context == null) return;
        BottomSheet sheet = new BottomSheet(context, false);
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        for (BlurPreset preset : BlurPreset.values()) {
            RadioColorCell cell = new RadioColorCell(context);
            cell.setTextAndValue(presetName(preset), BlurPreferences.getPreset() == preset);
            content.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
            cell.setOnClickListener(v -> {
                BlurPreferences.setPreset(preset);
                sheet.dismiss();
                changed.run();
            });
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            TextCheckCell background = new TextCheckCell(context);
            background.setTextAndCheck(LocaleController.getString(R.string.BackgroundBlurred), BlurPreferences.isBackgroundBlurEnabled(), false);
            content.addView(background, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
            background.setOnClickListener(v -> {
                BlurPreferences.setBackgroundBlurEnabled(!BlurPreferences.isBackgroundBlurEnabled());
                sheet.dismiss();
                changed.run();
            });
        }
        sheet.setTitle(LocaleController.getString(R.string.LiteOptionsBlur2));
        sheet.setCustomView(content);
        fragment.showDialog(sheet);
    }

    private BlurSettingsBottomSheet(BaseFragment fragment) {
        super(fragment.getParentActivity(), false);
        this.fragment = fragment;
        if (fragment.getFragmentView() instanceof SizeNotifierFrameLayout) {
            contentView = (SizeNotifierFrameLayout) fragment.getFragmentView();
        }
        Context context = fragment.getParentActivity();
        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);

        TextView saturationTextView = new TextView(context);
        saturationTextView.setText("Saturation " + (saturation * 5));
        ThemeBind.textColor(saturationTextView, Theme.key_dialogTextBlue2);
        saturationTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        saturationTextView.setLines(1);
        saturationTextView.setMaxLines(1);
        saturationTextView.setSingleLine(true);
        saturationTextView.setGravity((LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP);
        linearLayout.addView(saturationTextView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP, 21, 13, 21, 0));

        SeekBarView seekBar = new SeekBarView(context);
        seekBar.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                saturation = progress;
                saturationTextView.setText("Saturation " + (progress * 5));
                if (contentView != null) {
                    contentView.invalidateBlurredViews();
                    contentView.invalidateBlur();
                }
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {

            }
        });
        seekBar.setReportChanges(true);
        linearLayout.addView(seekBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 38, 0, 5, 4, 5, 0));


        TextView alphaTextView = new TextView(context);
        alphaTextView.setText("Alpha " + blurAlpha);
        ThemeBind.textColor(alphaTextView, Theme.key_dialogTextBlue2);
        alphaTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        alphaTextView.setLines(1);
        alphaTextView.setMaxLines(1);
        alphaTextView.setSingleLine(true);
        alphaTextView.setGravity((LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP);
        linearLayout.addView(alphaTextView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP, 21, 13, 21, 0));

        SeekBarView seekBar3 = new SeekBarView(context);
        seekBar3.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                alphaTextView.setText("Alpha " + blurAlpha);
                blurAlpha = progress;
                if (contentView != null) contentView.invalidateBlur();
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {

            }
        });
        seekBar3.setReportChanges(true);
        linearLayout.addView(seekBar3, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 38, 0, 5, 4, 5, 0));



        TextView radiusTextView = new TextView(context);
        radiusTextView.setText("Blur Radius");
        ThemeBind.textColor(radiusTextView, Theme.key_dialogTextBlue2);
        radiusTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        radiusTextView.setLines(1);
        radiusTextView.setMaxLines(1);
        radiusTextView.setSingleLine(true);
        radiusTextView.setGravity((LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP);
        linearLayout.addView(radiusTextView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP, 21, 13, 21, 0));

        SeekBarView seekBar2 = new SeekBarView(context);
        seekBar2.setDelegate(new SeekBarView.SeekBarViewDelegate() {
            @Override
            public void onSeekBarDrag(boolean stop, float progress) {
                blurRadius = progress;
                if (contentView != null) {
                    contentView.invalidateBlur();
                    contentView.invalidateBlurredViews();
                }
            }

            @Override
            public void onSeekBarPressed(boolean pressed) {
                if (contentView != null) contentView.invalidateBlurredViews();
            }
        });
        seekBar2.setReportChanges(true);
        linearLayout.addView(seekBar2, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 38, 0, 5, 4, 5, 0));

        linearLayout.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int i, int i1, int i2, int i3, int i4, int i5, int i6, int i7) {
                seekBar.setProgress(saturation);
                seekBar2.setProgress(blurRadius);
                seekBar3.setProgress(blurAlpha);
            }
        });

        ScrollView scrollView = new ScrollView(context);
        scrollView.addView(linearLayout);
        setCustomView(scrollView);
    }

    public static void onThemeApplyed() {
        blurAlpha = 1f - Color.alpha(Theme.getColor(Theme.key_chat_BlurAlpha, null, true)) / 255f;
    }
}
