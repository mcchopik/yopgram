package org.telegram.messenger;

import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;

import org.telegram.ui.Components.TextStyleSpan;

/** Local display protection, inspired by exteraGram's hidePhoneNumber preference. */
public final class YopgramPhone {
    private YopgramPhone() {}

    /** For ordinary labels that cannot render Telegram spoiler spans, conceal every digit. */
    public static String display(String formatted) {
        if (formatted == null || !YopgramConfig.isEnabled(YopgramConfig.Option.HIDE_PHONE)) return formatted;
        return formatted.replaceAll("[0-9]", "•");
    }

    public static CharSequence display(CharSequence formatted) {
        if (formatted == null || !YopgramConfig.isEnabled(YopgramConfig.Option.HIDE_PHONE)) return formatted;
        return display(formatted.toString());
    }

    public static CharSequence protect(String formatted) {
        if (formatted == null || !YopgramConfig.isEnabled(YopgramConfig.Option.HIDE_PHONE)) return formatted;
        String digits = formatted.replaceAll("\\D", "");
        if (digits.length() < 6) return formatted;
        SpannableString text = new SpannableString(formatted);
        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
        run.flags = TextStyleSpan.FLAG_STYLE_SPOILER;
        text.setSpan(new TextStyleSpan(run), 0, formatted.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** Applies the same local tap-to-reveal spoiler to a numeric Telegram user ID. */
    public static CharSequence protectTelegramId(long userId) {
        return protect(Long.toString(userId));
    }

    public static CharSequence protectInText(CharSequence message, String formattedPhone) {
        if (message == null || formattedPhone == null) return message;
        CharSequence protectedPhone = protect(formattedPhone);
        if (!(protectedPhone instanceof Spanned)) return message;
        Spanned source = (Spanned) protectedPhone;
        SpannableStringBuilder result = new SpannableStringBuilder(message);
        int offset = 0;
        while ((offset = message.toString().indexOf(formattedPhone, offset)) >= 0) {
            for (TextStyleSpan span : source.getSpans(0, source.length(), TextStyleSpan.class)) {
                TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun(span.getTextStyleRun());
                result.setSpan(new TextStyleSpan(run), offset + source.getSpanStart(span), offset + source.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            offset += formattedPhone.length();
        }
        return result;
    }
}
