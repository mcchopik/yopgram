package org.telegram.ui.Components.yopgram;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import org.telegram.messenger.AndroidUtilities;

/** Text wordmark so every size displays the same client name. */
public final class YopgramWordmarkDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    public YopgramWordmarkDrawable() { paint.setTypeface(AndroidUtilities.bold()); paint.setColor(0xFF222222); }
    @Override public void draw(Canvas canvas) {
        paint.setTextSize(getBounds().height());
        paint.setTextScaleX(1);
        paint.setTextScaleX(getBounds().width() / paint.measureText("Yopgram"));
        canvas.drawText("Yopgram", getBounds().left, getBounds().bottom - paint.descent(), paint);
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
