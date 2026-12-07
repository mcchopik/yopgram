// SPDX-License-Identifier: GPL-2.0-or-later
package org.telegram.messenger.plugins.yougram;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Per-plugin, per-account JSON persistence. Callers never receive the mutable backing maps. */
final class PluginStorage {
    private static final int MAX_BYTES = 512 * 1024;
    private final File file;
    private Map<String, Object> storage;
    private Map<String, Object> settings;

    PluginStorage(File directory) throws IOException {
        PluginFiles.directory(directory);
        file = new File(directory, "host-store.json");
        Map<String, Object> all = file.exists() ? PluginJson.object(PluginFiles.read(file, MAX_BYTES))
                : PluginJson.of("storage", new LinkedHashMap<>(), "settings", new LinkedHashMap<>());
        storage = new LinkedHashMap<>(PluginJson.map(all.get("storage")));
        settings = new LinkedHashMap<>(PluginJson.map(all.get("settings")));
        if (storage.size() > 1000 || settings.size() > 50) throw new PluginException("INVALID_STORAGE", "Stored entry limit exceeded");
        for (Map.Entry<String, Object> entry : storage.entrySet()) checkStorage(entry.getKey(), entry.getValue());
    }

    synchronized Object get(String key) throws PluginException {
        checkKey(key);
        return storage.get(key);
    }

    synchronized boolean set(String key, Object value) throws IOException {
        checkStorage(key, value);
        Map<String, Object> copy = new LinkedHashMap<>(storage);
        copy.put(key, value);
        if (copy.size() > 1000) throw new PluginException("STORAGE_LIMIT", "Storage allows at most 1000 keys");
        save(copy, settings);
        return true;
    }

    synchronized boolean delete(String key) throws IOException {
        checkKey(key);
        Map<String, Object> copy = new LinkedHashMap<>(storage);
        copy.remove(key);
        save(copy, settings);
        return true;
    }

    synchronized boolean clear() throws IOException {
        save(new LinkedHashMap<>(), settings);
        return true;
    }

    synchronized List<String> keys(String prefix) throws PluginException {
        if (prefix.length() > 128) throw new PluginException("INVALID_ARGUMENT", "Storage prefix is too long");
        List<String> keys = new ArrayList<>();
        for (String key : storage.keySet()) if (key.startsWith(prefix)) keys.add(key);
        Collections.sort(keys);
        return keys;
    }

    synchronized Map<String, Object> settings(PluginManifest manifest) throws PluginException {
        Map<String, Object> result = new LinkedHashMap<>();
        for (PluginManifest.Setting field : manifest.settings) {
            Object value = field.defaultValue;
            if (settings.containsKey(field.key)) {
                try { value = field.normalize(settings.get(field.key)); }
                catch (PluginException ignored) { /* A new manifest may change type, bounds or options. */ }
            }
            result.put(field.key, value);
        }
        return result;
    }

    synchronized Map<String, Object> setSettings(PluginManifest manifest, Map<String, ?> values) throws IOException {
        Map<String, Object> copy = settings(manifest);
        Map<String, Object> changed = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            Object value = manifest.setting(entry.getKey()).normalize(entry.getValue());
            if (!value.equals(copy.get(entry.getKey()))) changed.put(entry.getKey(), value);
            copy.put(entry.getKey(), value);
        }
        save(storage, copy);
        return changed;
    }

    private void save(Map<String, Object> nextStorage, Map<String, Object> nextSettings) throws IOException {
        byte[] bytes = PluginJson.bytes(PluginJson.of("storage", nextStorage, "settings", nextSettings));
        if (bytes.length > MAX_BYTES) throw new PluginException("STORAGE_LIMIT", "Host storage exceeds 512 KiB");
        PluginFiles.atomic(file, bytes);
        storage = new LinkedHashMap<>(nextStorage);
        settings = new LinkedHashMap<>(nextSettings);
    }

    private static void checkKey(String key) throws PluginException {
        if (key == null || key.isEmpty() || key.length() > 128 || key.indexOf('\0') >= 0) throw new PluginException("INVALID_ARGUMENT", "Invalid storage key");
    }

    private static void checkStorage(String key, Object value) throws PluginException {
        checkKey(key);
        if (!(value instanceof String) || ((String) value).getBytes(StandardCharsets.UTF_8).length > 64 * 1024) {
            throw new PluginException("INVALID_ARGUMENT", "Storage values must be strings of at most 64 KiB UTF-8");
        }
    }
}
