package org.telegram.ui.Cells;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.DialogsActivity;

/** Android Canvas port of the iOS-style three-line chat-list row used by Ghymegram. */
public class IosDialogCell extends DialogCell {

    public IosDialogCell(DialogsActivity fragment, Context context, boolean allowDrawFull,
                         boolean isDialogsSearch, int currentAccount,
                         Theme.ResourcesProvider resourcesProvider) {
        super(fragment, context, allowDrawFull, isDialogsSearch, currentAccount, resourcesProvider);
        messagePaddingStart = 80;
        applyIosFonts();
        applyCircularAvatar();
    }

    public IosDialogCell(Context context, boolean allowDrawFull, boolean isDialogsSearch) {
        this(null, context, allowDrawFull, isDialogsSearch, UserConfig.selectedAccount, null);
    }

    private void applyCircularAvatar() {
        int radius = dp(30);
        storyParams.avatarRadius = radius;
        avatarImage.setRoundRadius(radius);
    }

    private void applyIosFonts() {
        Theme.dialogs_namePaint[0].setTextSize(dp(16));
        Theme.dialogs_namePaint[1].setTextSize(dp(16));
        Theme.dialogs_nameEncryptedPaint[0].setTextSize(dp(16));
        Theme.dialogs_nameEncryptedPaint[1].setTextSize(dp(16));
        Theme.dialogs_messagePaint[0].setTextSize(dp(15));
        Theme.dialogs_messagePaint[1].setTextSize(dp(15));
        Theme.dialogs_messagePrintingPaint[0].setTextSize(dp(15));
        Theme.dialogs_messagePrintingPaint[1].setTextSize(dp(15));
        Theme.dialogs_messageNamePaint.setTextSize(dp(15));
        Theme.dialogs_timePaint.setTextSize(dp(14));
        Theme.dialogs_timePaintBold.setTextSize(dp(14));
        Theme.dialogs_timePaintBoldAccent.setTextSize(dp(14));
        Theme.dialogs_countTextPaint2.setTextSize(dp(12));
    }

    @Override
    public boolean update(int mask, boolean animated) {
        boolean changed = super.update(mask, animated);
        applyCircularAvatar();
        return changed;
    }

    @Override
    public void buildLayout() {
        super.buildLayout();
        applyIosFonts();
        RectF avatarRect = storyParams.originalAvatarRect;
        float size = dp(60);
        if (avatarRect.width() > 0 && avatarRect.width() != size) {
            float delta = (size - avatarRect.width()) / 2f;
            avatarRect.left -= delta;
            avatarRect.top -= delta;
            avatarRect.right += delta;
            avatarRect.bottom += delta;
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        useForceThreeLines = true;
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Paint divider = Theme.dividerPaint;
        int alpha = divider == null ? 0 : divider.getAlpha();
        if (divider != null) {
            divider.setAlpha(0);
        }
        try {
            super.onDraw(canvas);
        } finally {
            if (divider != null) {
                divider.setAlpha(alpha);
            }
        }
        if (divider == null) {
            return;
        }
        int startInset = dp(messagePaddingStart + 6);
        int endInset = dp(16);
        float y = getMeasuredHeight() - 1f;
        divider.setAlpha((int) (alpha * 0.5f));
        if (LocaleController.isRTL) {
            canvas.drawLine(endInset, y, getMeasuredWidth() - startInset, y, divider);
        } else {
            canvas.drawLine(startInset, y, getMeasuredWidth() - endInset, y, divider);
        }
        divider.setAlpha(alpha);
    }
}
