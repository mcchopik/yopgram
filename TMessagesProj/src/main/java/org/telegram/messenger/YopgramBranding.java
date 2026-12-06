package org.telegram.messenger;

import java.util.regex.Pattern;

/** Rebrands UI templates only; never run this over messages or user-provided text. */
public final class YopgramBranding {
    private static final Pattern NAME = Pattern.compile(
            "(?<![\\p{L}\\p{N}_./@-])(?:telegram|телеграмм?(?:а|е|у|ом|і|ові)?)(?![\\p{L}\\p{N}_/@-]|\\.[\\p{L}\\p{N}])"
                    + "|تيليجرام|تلغرام|تلگرام|텔레그램",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private YopgramBranding() {}

    public static String replace(String template) {
        return template == null ? null : NAME.matcher(template).replaceAll("Yopgram");
    }
}
