package org.telegram.messenger.badges;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Strict, bounded decoding with a whitelist DTO. Unknown fields are discarded, never retained. */
final class BadgeCodec {
    static final int MAX_BADGES = 32;
    static final int MAX_RESPONSE_BYTES = 32 * 1024;

    static List<Badge> badges(byte[] bytes, long nowSeconds) throws IOException {
        try (JsonReader reader = reader(bytes)) {
            reader.beginObject();
            Set<String> fields = new HashSet<>();
            List<Badge> badges = null;
            while (reader.hasNext()) {
                String name = member(reader, fields);
                if (name.equals("badges")) {
                    badges = new ArrayList<>();
                    Set<String> ids = new HashSet<>();
                    reader.beginArray();
                    int count = 0;
                    while (reader.hasNext()) {
                        if (++count > MAX_BADGES) throw invalid();
                        Badge badge = badge(reader);
                        if (!ids.add(badge.id)) throw invalid();
                        if (!badge.isExpired(nowSeconds)) badges.add(badge);
                    }
                    reader.endArray();
                } else {
                    discard(reader, 0);
                }
            }
            reader.endObject();
            if (badges == null || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            badges.sort(Comparator.comparing(value -> value.id));
            return Collections.unmodifiableList(badges);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw invalid();
        }
    }

    static BadgeRequestReceipt receipt(byte[] bytes) throws IOException {
        try (JsonReader reader = reader(bytes)) {
            reader.beginObject();
            Set<String> fields = new HashSet<>();
            boolean received = false;
            boolean unverified = false;
            while (reader.hasNext()) {
                String name = member(reader, fields);
                if (name.equals("status")) {
                    received = string(reader).equals("received");
                } else if (name.equals("identity_verified")) {
                    if (reader.peek() != JsonToken.BOOLEAN) throw invalid();
                    unverified = !reader.nextBoolean();
                } else {
                    discard(reader, 0);
                }
            }
            reader.endObject();
            if (!received || !unverified || reader.peek() != JsonToken.END_DOCUMENT) throw invalid();
            return BadgeRequestReceipt.RECEIVED_UNVERIFIED;
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw invalid();
        }
    }

    static byte[] request(long currentUserId, String badgeId) {
        if (!Badge.isValidUserId(currentUserId) || !Badge.isValidId(badgeId)) {
            throw new IllegalArgumentException("Invalid request");
        }
        // Both inputs have a restricted alphabet; no profile, proof, session or authorization data.
        return ("{\"telegram_user_id\":\"" + currentUserId + "\",\"badge_id\":\"" + badgeId + "\"}")
                .getBytes(StandardCharsets.UTF_8);
    }

    static List<Badge> active(List<Badge> badges, long nowSeconds) {
        ArrayList<Badge> result = new ArrayList<>();
        for (Badge badge : badges) {
            if (!badge.isExpired(nowSeconds)) result.add(badge);
        }
        return Collections.unmodifiableList(result);
    }

    private static Badge badge(JsonReader reader) throws IOException {
        reader.beginObject();
        Set<String> fields = new HashSet<>();
        String id = null, label = null, color = null, awardedBy = null;
        Long expiresAt = null;
        while (reader.hasNext()) {
            String name = member(reader, fields);
            switch (name) {
                case "id": id = string(reader); break;
                case "label": label = string(reader); break;
                case "color": color = string(reader); break;
                case "awarded_by": awardedBy = string(reader); break;
                case "expires_at":
                    if (reader.peek() == JsonToken.NULL) {
                        reader.nextNull();
                    } else {
                        if (reader.peek() != JsonToken.NUMBER) throw invalid();
                        String seconds = reader.nextString();
                        if (!seconds.matches("[1-9][0-9]{0,15}")) throw invalid();
                        expiresAt = Long.parseLong(seconds);
                    }
                    break;
                default: discard(reader, 0);
            }
        }
        reader.endObject();
        if (!fields.contains("expires_at")) throw invalid();
        return new Badge(id, label, color, awardedBy, expiresAt);
    }

    private static JsonReader reader(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_RESPONSE_BYTES) throw invalid();
        try {
            String json = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            JsonReader reader = new JsonReader(new StringReader(json));
            reader.setStrictness(Strictness.STRICT);
            return reader;
        } catch (CharacterCodingException exception) {
            throw invalid();
        }
    }

    private static String string(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw invalid();
        return reader.nextString();
    }

    private static String member(JsonReader reader, Set<String> fields) throws IOException {
        String name = reader.nextName();
        if (name.length() > 64 || fields.size() >= 32 || !fields.add(name)) throw invalid();
        return name;
    }

    private static void discard(JsonReader reader, int depth) throws IOException {
        if (depth > 8) throw invalid();
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                reader.beginObject();
                Set<String> fields = new HashSet<>();
                while (reader.hasNext()) {
                    member(reader, fields);
                    discard(reader, depth + 1);
                }
                reader.endObject();
                break;
            case BEGIN_ARRAY:
                reader.beginArray();
                int count = 0;
                while (reader.hasNext()) {
                    if (++count > 128) throw invalid();
                    discard(reader, depth + 1);
                }
                reader.endArray();
                break;
            case STRING: case NUMBER: reader.nextString(); break;
            case BOOLEAN: reader.nextBoolean(); break;
            case NULL: reader.nextNull(); break;
            default: throw invalid();
        }
    }

    private static IOException invalid() {
        return new IOException("Invalid badge response");
    }
}
