package org.telegram.ui.Components.yopgram;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.YopgramConfig;
import org.telegram.ui.Components.ExpressiveScrollAnimator;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProviderBuilder;
import org.telegram.utils.glass.source.GlassSourceBitmap;

import static org.telegram.messenger.AndroidUtilities.dp;

/** One small, owned blur per portrait. Never mutates or retains the image receiver's bitmap. */
public final class PortraitGlass {
    private final GlassSourceBitmap source = new GlassSourceBitmap();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF destination = new RectF();
    private int generation;
    private BlurredBackgroundDrawable tray;

    private Bitmap blur(Bitmap photo) {
        if (photo == null || photo.isRecycled() || LiteMode.isPowerSaverApplied()
                || Build.VERSION.SDK_INT >= 26 && photo.getConfig() == Bitmap.Config.HARDWARE) return null;
        final float multiplier = YopgramConfig.getBlurMultiplier();
        if (multiplier <= 0f) return null;
        if (generation != photo.getGenerationId() || source.getBitmap() == null) {
            Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            destination.set(0, 0, 48, 48);
            paint.setAlpha(255);
            new Canvas(bitmap).drawBitmap(photo, null, destination, paint);
            Utilities.stackBlurBitmap(bitmap, Math.max(2, Math.round(7f * multiplier)));
            source.setBitmap(bitmap);
            generation = photo.getGenerationId();
        }
        return source.getBitmap();
    }

    public void draw(View view, Canvas canvas, Bitmap photo, int height, boolean call) {
        Bitmap bitmap = blur(photo);
        if (bitmap == null || height <= 0) return;
        float size = Math.max(view.getWidth(), height);
        if (!call && view.isShown() && ExpressiveScrollAnimator.animationsEnabled(view.getContext())) {
            MediaController media = MediaController.getInstance();
            MessageObject track = media.getPlayingMessageObject();
            if (track != null && track.isMusic() && !media.isMessagePaused()) {
                size *= 1.06f + .06f * (float) Math.sin(track.audioProgress * track.getDuration() * Math.PI * 2);
                view.postInvalidateDelayed(33);
            }
        }
        float x = (view.getWidth() - size) * .5f, y = (height - size) * .5f;
        destination.set(x, y, x + size, y + size);
        paint.setAlpha(call ? 189 : 58);
        canvas.save();
        canvas.clipRect(0, 0, view.getWidth(), height);
        canvas.drawBitmap(bitmap, null, destination, paint);
        if (call) canvas.drawColor(0x63000000);
        canvas.restore();
    }

    public void drawTray(View view, Canvas canvas, Bitmap photo) {
        Bitmap bitmap = blur(photo);
        if (bitmap == null) source.setBitmap(null);
        if (tray == null) {
            BlurredBackgroundDrawableViewFactory factory = new BlurredBackgroundDrawableViewFactory(source);
            factory.setLiquidGlassEffectAllowed(true);
            tray = factory.create(view, new BlurredBackgroundProviderBuilder(null)
                    .setBackgroundColor((provider, dark) -> 0x990e101b)
                    .setStrokeColorTop(0x78ffffff, 0x78ffffff)
                    .setStrokeColorBottom(0x2effffff, 0x2effffff)
                    .setShadowColor(0x30000000, 0x30000000).build());
        }
        source.setParentSize(view.getWidth(), view.getHeight(), 0);
        tray.setRadius(dp(32));
        tray.setBounds(dp(5), 0, view.getWidth() - dp(5), view.getHeight());
        tray.draw(canvas);
    }
}
