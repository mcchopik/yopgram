package org.telegram.ui.Cells;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.exteragram.messenger.ios.IosMetrics;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatMessageSharedResources;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.ActionBar.Theme;

/** iOS-style text row, with Telegram's existing message, selection and gesture handling. */
public class IosChatMessageCell extends ChatMessageCell {

    private final Paint separatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public IosChatMessageCell(Context context, int currentAccount, boolean canDrawBackgroundInParent,
                              ChatMessageSharedResources sharedResources,
                              Theme.ResourcesProvider resourcesProvider) {
        super(context, currentAccount, canDrawBackgroundInParent, sharedResources, resourcesProvider);
        separatorPaint.setStrokeWidth(Math.max(1f, AndroidUtilities.dp(0.5f)));
    }

    @Override
    public void drawBackgroundInternal(Canvas canvas, boolean fromParent) {
        if (!isFlatIncomingText()) {
            super.drawBackgroundInternal(canvas, fromParent);
            return;
        }
        boolean previous = drawBackground;
        drawBackground = false;
        try {
            super.drawBackgroundInternal(canvas, fromParent);
        } finally {
            drawBackground = previous;
        }
        if (!fromParent) {
            int left = AndroidUtilities.dp(IosMetrics.CHAT_MESSAGE_AVATAR_HEADER_INSET
                    + IosMetrics.CHAT_MESSAGE_AVATAR_HEADER_SIZE
                    + IosMetrics.CHAT_MESSAGE_BUBBLELESS_AVATAR_GAP);
            int right = getWidth() - AndroidUtilities.dp(IosMetrics.CHAT_MESSAGE_BUBBLELESS_MARGIN);
            if (right > left) {
                separatorPaint.setColor((getThemedColor(Theme.key_chat_serviceText) & 0x00FFFFFF) | 0x1A000000);
                float y = getHeight() - separatorPaint.getStrokeWidth();
                canvas.drawLine(left, y, right, y, separatorPaint);
            }
        }
    }

    @Override
    int getExtraTextX() {
        return isFlatIncomingText() ? 0 : super.getExtraTextX();
    }

    private boolean isFlatIncomingText() {
        return currentMessageObject != null
                && !currentMessageObject.isOutOwner()
                && !mediaBackground
                && currentMessageObject.type == MessageObject.TYPE_TEXT
                && !hasLinkPreview && !hasGamePreview && !hasInvoicePreview
                && !widePosts
                && (botButtons == null || botButtons.isEmpty());
    }
}
