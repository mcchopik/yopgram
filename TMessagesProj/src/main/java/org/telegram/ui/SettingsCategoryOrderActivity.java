package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

/** Edits only the category section displayed by SettingsActivity. Changes are saved on each drop. */
public class SettingsCategoryOrderActivity extends UniversalFragment {
    private static final int RESTORE_DEFAULT = -1;
    private int reorderSection;

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.YopgramSettingsOrder);
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        listView.listenReorder((section, items) -> {
            if (section == reorderSection) SettingsCategoryOrder.save(items);
        });
        listView.allowReorder(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        reorderSection = SettingsCategoryOrder.fillItems(items, adapter, true);
        items.add(UItem.asShadow(getString(R.string.YopgramSettingsOrderInfo)));
        items.add(UItem.asButton(RESTORE_DEFAULT, R.drawable.msg_reset, getString(R.string.YopgramSettingsOrderReset)).accent());
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (listView.isReordering()) return;
        if (item.id == RESTORE_DEFAULT) {
            listView.adapter.reorderDone();
            SettingsCategoryOrder.reset();
            listView.adapter.update(true);
        } else if (item.instanceOf(SettingsActivity.SettingCell.Factory.class) && SettingsCategoryOrder.isCategory(item.id)) {
            // Also allow moving rows without a drag gesture (e.g. with a screen reader).
            final boolean canMoveUp = position > 0;
            final boolean canMoveDown = position < SettingsCategoryOrder.load().size() - 1;
            final ArrayList<CharSequence> choices = new ArrayList<>();
            if (canMoveUp) choices.add(getString(R.string.YopgramSettingsOrderMoveUp));
            if (canMoveDown) choices.add(getString(R.string.YopgramSettingsOrderMoveDown));
            showDialog(new AlertDialog.Builder(getContext(), getResourceProvider())
                    .setTitle(item.text)
                    .setItems(choices.toArray(new CharSequence[0]), (dialog, which) -> {
                        int from = listView.findPositionByItemId(item.id);
                        if (from < 0) return;
                        int to = from + (canMoveUp && which == 0 ? -1 : 1);
                        listView.adapter.swapElements(from, to);
                        listView.adapter.reorderDone();
                    }).create());
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false; // UniversalRecyclerView starts category drags on long press.
    }

    @Override
    public void onPause() {
        if (listView != null) listView.adapter.reorderDone();
        super.onPause();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (listView != null) listView.adapter.update(false);
    }
}
