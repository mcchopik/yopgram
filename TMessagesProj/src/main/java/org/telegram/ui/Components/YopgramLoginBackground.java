package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

/** The sign-in screen follows the current chat palette, including the dark theme. */
public final class YopgramLoginBackground extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        paint.setShader(new LinearGradient(0, bounds.top, bounds.right, bounds.bottom,
                Theme.getColor(Theme.key_windowBackgroundGray),
                Theme.getColor(Theme.key_chat_wallpaper), Shader.TileMode.CLAMP));
        canvas.drawRect(bounds, paint);
        paint.setShader(null);
        float radius = AndroidUtilities.dp(24);
        paint.setColor(Theme.multAlpha(Theme.getColor(Theme.key_chat_outBubble), 0.5f));
        canvas.drawRoundRect(bounds.right * 0.3f, bounds.top + radius, bounds.right + radius,
                bounds.top + radius * 5, radius, radius, paint);
        paint.setColor(Theme.multAlpha(Theme.getColor(Theme.key_chat_inBubble), 0.6f));
        canvas.drawRoundRect(-radius, bounds.bottom - radius * 6, bounds.right * 0.7f,
                bounds.bottom - radius, radius, radius, paint);
    }
    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter filter) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
