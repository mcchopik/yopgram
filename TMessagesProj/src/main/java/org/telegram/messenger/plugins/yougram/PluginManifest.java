// SPDX-License-Identifier: GPL-2.0-or-later
// Interface attribution: julfy-0/Yougram SDK 2.4, master 636782ab13d0e9522a3d4d186cac91fb6d161d8d.
// Independently implemented validation; see jni/yopgram_plugins/README.md for the contract source.
package org.telegram.messenger.plugins.yougram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Immutable, validated SDK 2.1–2.4 manifest and settings schema for UI rendering. */
public final class PluginManifest {
    public static final Set<String> PERMISSIONS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            "chat.read", "chat.send", "chat.modify", "network", "hooks", "ui", "ipc", "theme", "profile")));
    public final String id, name, version, api, entry, author, description, icon;
    public final int minor, priority;
    public final Set<String> permissions;
    public final List<Setting> settings;

    public static final class Setting {
        public final String key, type, title, description;
        public final Object defaultValue;
        public final Map<String, String> options;
        public final Double min, max;

        Setting(Map<String, Object> json) throws PluginException {
            key = text(json, "key", null, 40);
            require(key.matches("[a-z0-9_]{1,40}"), "Invalid setting key");
            type = text(json, "type", "text", 16).toLowerCase(Locale.ROOT);
            require(Arrays.asList("text", "switch", "number", "choice").contains(type), "Unknown setting type");
            title = text(json, "title", key, 120);
            description = text(json, "description", "", 4096);
            Map<String, String> choices = new LinkedHashMap<>();
            for (Object option : array(json, "options", 100)) {
                String value, label;
                if (option instanceof Map) {
                    Map<String, Object> item = PluginJson.map(option);
                    value = text(item, "value", null, 4096);
                    label = text(item, "title", value, 120);
                } else {
                    require(option instanceof String || option instanceof Number || option instanceof Boolean, "Invalid option");
                    value = option.toString();
                    label = value;
                }
                require(!choices.containsKey(value), "Duplicate setting option");
                choices.put(value, label);
            }
            options = Collections.unmodifiableMap(choices);
            require(!type.equals("choice") || !options.isEmpty(), "Choice requires options");
            min = bound(json, "min");
            max = bound(json, "max");
            require(min == null || max == null || min <= max, "Invalid setting bounds");
            Object fallback = type.equals("switch") ? false : type.equals("number") ? 0L
                    : type.equals("choice") ? options.keySet().iterator().next() : "";
            defaultValue = normalize(json.containsKey("default") ? json.get("default") : fallback);
        }

        /** String inputs from a settings form are normalized to the SDK's typed JSON values. */
        public Object normalize(Object value) throws PluginException {
            if (type.equals("switch")) {
                if (value instanceof Boolean) return value;
                require("true".equals(value) || "false".equals(value), key + " expects true or false");
                return "true".equals(value);
            }
            if (type.equals("number")) {
                require(value instanceof Number || value instanceof String, key + " expects a number");
                double n;
                try { n = Double.parseDouble(value.toString().trim()); }
                catch (NumberFormatException e) { throw new PluginException("INVALID_SETTING", key + " expects a number"); }
                require(!Double.isNaN(n) && !Double.isInfinite(n), "Number must be finite");
                require((min == null || n >= min) && (max == null || n <= max), key + " is outside its bounds");
                if (n == Math.rint(n) && Math.abs(n) < 1e15) return (long) n;
                return n;
            }
            require(value instanceof String, key + " expects text");
            String s = (String) value;
            require(s.length() <= 4096, "Setting text exceeds 4096 characters");
            require(!type.equals("choice") || options.containsKey(s), "Unknown choice for " + key);
            PluginJson.bytes(s); // Reject unpaired surrogates as well as malformed persisted values.
            return s;
        }

        private static Double bound(Map<String, Object> json, String key) throws PluginException {
            if (!json.containsKey(key)) return null;
            require(json.get(key) instanceof Number, "Invalid numeric bound");
            double n = ((Number) json.get(key)).doubleValue();
            require(!Double.isInfinite(n) && !Double.isNaN(n), "Invalid numeric bound");
            return n;
        }
    }

    public static PluginManifest parse(byte[] bytes) throws PluginException {
        require(bytes.length <= 128 * 1024, "Manifest exceeds 128 KiB");
        return new PluginManifest(PluginJson.object(bytes));
    }

    private PluginManifest(Map<String, Object> json) throws PluginException {
        id = text(json, "id", null, 120);
        require(id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,119}"), "Invalid plugin id");
        name = text(json, "name", null, 120);
        require(!name.trim().isEmpty(), "Empty plugin name");
        version = text(json, "version", null, 120);
        require(!version.trim().isEmpty(), "Empty plugin version");
        api = text(json, "api", null, 16).trim();
        require(api.matches("2\\.[1-4]"), "Supported plugin API versions are 2.1–2.4");
        minor = api.charAt(2) - '0';
        entry = text(json, "entry", "libplugin.so", 103);
        require(entry.matches("[A-Za-z0-9._-]{1,100}\\.so"), "entry must be a .so filename");
        require(!json.containsKey("bundled") || Boolean.FALSE.equals(json.get("bundled")), "Imported plugins cannot be bundled");
        Object order = json.containsKey("priority") ? json.get("priority") : 0L;
        require(order instanceof Number && ((Number) order).doubleValue() == ((Number) order).intValue(), "Invalid priority");
        priority = ((Number) order).intValue();
        require(priority >= -100 && priority <= 100, "priority must be -100..100");
        author = text(json, "author", "Unknown", 256);
        description = text(json, "description", "", 8192);
        icon = text(json, "icon", "", 240);
        if (!icon.isEmpty()) {
            PluginInstaller.safePath(icon, false);
            String ext = icon.substring(icon.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            require(Arrays.asList("png", "webp", "jpg", "jpeg", "svg", "xml").contains(ext), "Unsupported icon type");
            require(minor >= 3 || (!ext.equals("svg") && !ext.equals("xml")), "Vector icons require API 2.3+");
        }
        Set<String> requested = new LinkedHashSet<>();
        for (Object permission : array(json, "permissions", PERMISSIONS.size())) {
            require(permission instanceof String && PERMISSIONS.contains(permission), "Unknown permission");
            require(requested.add((String) permission), "Duplicate permission");
        }
        permissions = Collections.unmodifiableSet(requested);
        List<Setting> fields = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        for (Object raw : array(json, "settings", 50)) {
            Setting field = new Setting(PluginJson.map(raw));
            require(keys.add(field.key), "Duplicate setting key");
            fields.add(field);
        }
        settings = Collections.unmodifiableList(fields);
    }

    public Setting setting(String key) throws PluginException {
        for (Setting s : settings) if (s.key.equals(key)) return s;
        throw new PluginException("INVALID_SETTING", "Unknown setting: " + key);
    }

    static List<?> array(Map<String, ?> json, String key, int limit) throws PluginException {
        if (!json.containsKey(key)) return Collections.emptyList();
        Object raw = json.get(key);
        require(raw instanceof List && ((List<?>) raw).size() <= limit, "Invalid or oversized array: " + key);
        return (List<?>) raw;
    }

    static String text(Map<String, ?> json, String key, String fallback, int limit) throws PluginException {
        String s = fallback == null ? PluginJson.string(json, key) : PluginJson.string(json, key, fallback);
        require(s.length() <= limit && s.indexOf('\0') < 0, "Invalid or oversized string: " + key);
        return s;
    }

    static void require(boolean condition, String message) throws PluginException {
        if (!condition) throw new PluginException("INVALID_MANIFEST", message);
    }
}
