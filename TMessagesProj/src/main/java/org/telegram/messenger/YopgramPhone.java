package org.telegram.messenger;

import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;

import org.telegram.PhoneFormat.CallingCodeInfo;
import org.telegram.PhoneFormat.PhoneFormat;
import org.telegram.ui.Components.TextStyleSpan;

/** Local display protection, inspired by exteraGram's hidePhoneNumber preference. */
public final class YopgramPhone {
    private YopgramPhone() {}

    public static CharSequence protect(String formatted) {
        if (formatted == null || !YopgramConfig.isEnabled(YopgramConfig.Option.HIDE_PHONE)) return formatted;
        String digits = formatted.replaceAll("\\D", "");
        if (digits.length() < 6) return formatted;
        CallingCodeInfo info = PhoneFormat.getInstance().findCallingCodeInfo(digits);
        int prefix = info == null ? 1 : info.callingCode.length();
        int start = -1, end = formatted.length(), count = 0;
        for (int i = 0; i < formatted.length(); i++) {
            if (!Character.isDigit(formatted.charAt(i))) continue;
            if (count == prefix) start = i;
            if (count == digits.length() - 2) { end = i; break; }
            count++;
        }
        if (start < 0 || start >= end) return formatted;
        SpannableString text = new SpannableString(formatted);
        TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun();
        run.flags = TextStyleSpan.FLAG_STYLE_SPOILER;
        text.setSpan(new TextStyleSpan(run), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    public static CharSequence protectInText(CharSequence message, String formattedPhone) {
        if (message == null || formattedPhone == null) return message;
        CharSequence protectedPhone = protect(formattedPhone);
        if (!(protectedPhone instanceof Spanned)) return message;
        int offset = message.toString().indexOf(formattedPhone);
        if (offset < 0) return message;

        Spanned source = (Spanned) protectedPhone;
        SpannableStringBuilder result = new SpannableStringBuilder(message);
        for (TextStyleSpan span : source.getSpans(0, source.length(), TextStyleSpan.class)) {
            TextStyleSpan.TextStyleRun run = new TextStyleSpan.TextStyleRun(span.getTextStyleRun());
            result.setSpan(new TextStyleSpan(run), offset + source.getSpanStart(span), offset + source.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result;
    }

    public static String masked(String formatted) {
        CharSequence text = protect(formatted);
        if (!(text instanceof Spanned)) return formatted;
        Spanned spans = (Spanned) text;
        StringBuilder result = new StringBuilder(formatted);
        for (TextStyleSpan span : spans.getSpans(0, text.length(), TextStyleSpan.class)) {
            for (int i = spans.getSpanStart(span); i < spans.getSpanEnd(span); i++) {
                if (Character.isDigit(result.charAt(i))) result.setCharAt(i, '•');
            }
        }
        return result.toString();
    }
}
