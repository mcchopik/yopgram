package org.telegram.ui.Cells;

import android.content.Context;
import org.telegram.messenger.ChatMessageSharedResources;
import org.telegram.ui.ActionBar.Theme;

/** iOS-style integration point which deliberately retains Telegram's native message bubbles. */
public class IosChatMessageCell extends ChatMessageCell {

    public IosChatMessageCell(Context context, int currentAccount, boolean canDrawBackgroundInParent,
                              ChatMessageSharedResources sharedResources,
                              Theme.ResourcesProvider resourcesProvider) {
        super(context, currentAccount, canDrawBackgroundInParent, sharedResources, resourcesProvider);
    }
}
