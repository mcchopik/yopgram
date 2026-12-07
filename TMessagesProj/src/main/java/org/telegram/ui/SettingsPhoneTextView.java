package org.telegram.ui;

import android.content.Context;
import android.text.Spanned;
import android.view.View;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.ui.Components.spoilers.SpoilersTextView;

/** Uses the normal spoiler reveal animation and conceals it again when the view leaves the screen. */
final class SettingsPhoneTextView extends SpoilersTextView {
    SettingsPhoneTextView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context, resourcesProvider);
    }

    boolean hasSpoilers() {
        return hasSpoilers(getText());
    }

    static boolean hasSpoilers(CharSequence value) {
        if (value instanceof Spanned) {
            final Spanned text = (Spanned) value;
            for (TextStyleSpan span : text.getSpans(0, text.length(), TextStyleSpan.class)) {
                if (span.isSpoiler()) return true;
            }
        }
        return false;
    }

    boolean isSpoilerRevealed() {
        return !hasSpoilers() || areSpoilersRevealed();
    }

    void resetSpoilers() {
        if (hasSpoilers()) setText(getText());
    }

    @Override
    protected void onDetachedFromWindow() {
        resetSpoilers();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) resetSpoilers();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) resetSpoilers();
    }
}
