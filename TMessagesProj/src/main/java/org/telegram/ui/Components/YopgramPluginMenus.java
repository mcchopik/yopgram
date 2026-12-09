package org.telegram.ui.Components;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.plugins.extera.ExteraTelegramHooks;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public final class YopgramPluginMenus {
    private YopgramPluginMenus() {}

    public static Map<String, Object> context(BaseFragment fragment, long dialogId, TLRPC.User user,
            TLRPC.UserFull userFull, TLRPC.Chat chat, TLRPC.ChatFull chatFull,
            TLRPC.EncryptedChat encryptedChat, MessageObject message, MessageObject.GroupedMessages group) {
        Map<String, Object> result = new HashMap<>();
        result.put("fragment", fragment);
        result.put("account", fragment.getCurrentAccount());
        result.put("dialog_id", dialogId);
        if (fragment.getParentActivity() != null) result.put("context", fragment.getParentActivity());
        if (user != null) { result.put("user", user); result.put("userId", user.id); }
        if (chat != null) { result.put("chat", chat); result.put("chatId", chat.id); }
        if (userFull != null) result.put("userFull", userFull);
        if (chatFull != null) result.put("chatFull", chatFull);
        if (encryptedChat != null) result.put("encryptedChat", encryptedChat);
        if (message != null) result.put("message", message);
        if (group != null) result.put("groupedMessages", group);
        return result;
    }

    public static void fill(ActionBarMenuItem menu, ArrayList<View> previous, String location,
            Map<String, Object> context, Theme.ResourcesProvider resourcesProvider) {
        for (View view : previous) {
            view.setOnClickListener(null);
            view.setOnLongClickListener(null);
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
        }
        previous.clear();
        for (ExteraTelegramHooks.MenuAction action : ExteraTelegramHooks.menu(location, context)) {
            ActionBarMenuSubItem cell = createItem(menu.getContext(), resourcesProvider, action, menu::closeSubMenu);
            // The overload without an ID preserves the row's callbacks, including in menu overlays.
            menu.addSubItem(cell, LayoutHelper.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            previous.add(cell);
        }
    }

    public static void fill(ActionBarPopupWindow.ActionBarPopupWindowLayout menu, String location,
            Map<String, Object> context, Theme.ResourcesProvider resourcesProvider, Runnable dismiss) {
        for (ExteraTelegramHooks.MenuAction action : ExteraTelegramHooks.menu(location, context)) {
            menu.addView(createItem(menu.getContext(), resourcesProvider, action, dismiss),
                    LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
    }

    private static ActionBarMenuSubItem createItem(Context context, Theme.ResourcesProvider resourcesProvider,
            ExteraTelegramHooks.MenuAction action, Runnable dismiss) {
        ActionBarMenuSubItem cell = new ActionBarMenuSubItem(context, false, false, resourcesProvider);
        cell.setTextAndIcon(action.text, action.icon);
        cell.setMinimumWidth(AndroidUtilities.dp(196));
        if (!TextUtils.isEmpty(action.subtext)) {
            cell.setSubtext(action.subtext);
            cell.setItemHeight(56);
        }
        bindActions(cell, action, dismiss);
        return cell;
    }

    private static void bindActions(ActionBarMenuSubItem cell, ExteraTelegramHooks.MenuAction action,
            Runnable dismiss) {
        cell.setOnClickListener(view -> {
            if (!view.isEnabled()) return;
            view.setEnabled(false);
            dismiss.run();
            action.click.run();
        });
        if (action.longClick != null) {
            cell.setOnLongClickListener(view -> {
                if (view.isEnabled()) {
                    view.setEnabled(false);
                    dismiss.run();
                    action.longClick.run();
                }
                return true;
            });
        }
    }

    public static void fill(ItemOptions options, String location, Map<String, Object> context) {
        for (ExteraTelegramHooks.MenuAction action : ExteraTelegramHooks.menu(location, context)) {
            options.add(action.icon, action.text, action.subtext, null);
            ActionBarMenuSubItem cell = options.getLast();
            if (cell != null) {
                cell.setItemHeight(TextUtils.isEmpty(action.subtext) ? 48 : 56);
                bindActions(cell, action, options::dismiss);
            }
        }
    }
}
