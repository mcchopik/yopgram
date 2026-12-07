package org.telegram.messenger.badges;

import java.util.Locale;
import java.util.regex.Pattern;

/** Only the five deliberately public fields returned by GET /v1/badges/{id}. */
public final class Badge {
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{0,31}");
    private static final Pattern COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    static final long MAX_USER_ID = 4503599627370495L;
    static final long MAX_SAFE_INTEGER = 9007199254740991L;

    public final String id;
    public final String label;
    public final String color;
    /** Maps to awarded_by. This is public attribution, not authenticated issuer identity. */
    public final String awardedBy;
    /** Maps to expires_at: Unix seconds, or null. */
    public final Long expiresAt;

    Badge(String id, String label, String color, String awardedBy, Long expiresAt) {
        if (!isValidId(id) || !isSafeText(label) || !isSafeText(awardedBy)
                || color == null || !COLOR.matcher(color).matches()
                || (expiresAt != null && (expiresAt <= 0 || expiresAt > MAX_SAFE_INTEGER))) {
            throw new IllegalArgumentException("Invalid public badge");
        }
        this.id = id;
        this.label = label;
        this.color = color.toUpperCase(Locale.ROOT);
        this.awardedBy = awardedBy;
        this.expiresAt = expiresAt;
    }

    public boolean isExpired(long unixSeconds) {
        return expiresAt != null && expiresAt <= unixSeconds;
    }

    public static boolean isValidId(String id) {
        return id != null && ID.matcher(id).matches();
    }

    static boolean isValidUserId(long id) {
        return id > 0 && id <= MAX_USER_ID;
    }

    static boolean isSafeText(String text) {
        if (text == null || text.isEmpty() || text.codePointCount(0, text.length()) > 64
                || isSpace(text.codePointAt(0)) || isSpace(text.codePointBefore(text.length()))) {
            return false;
        }
        for (int offset = 0; offset < text.length();) {
            int point = text.codePointAt(offset);
            if (point <= 0x1f || (point >= 0x7f && point <= 0x9f)
                    || (point >= 0x2028 && point <= 0x202e)
                    || (point >= 0x2066 && point <= 0x2069)
                    || (point >= 0xd800 && point <= 0xdfff)
                    || (Character.getType(point) == Character.FORMAT && point != 0x200c && point != 0x200d)) {
                return false;
            }
            offset += Character.charCount(point);
        }
        return true;
    }

    private static boolean isSpace(int point) {
        return Character.isWhitespace(point) || Character.isSpaceChar(point) || point == 0xfeff;
    }
}
