package org.telegram.messenger.badges;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Private process memory only. No HTTP/disk cache, stale fallback, or serialized account directory. */
final class BadgeCache {
    interface Clock { long milliseconds(); }
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final int capacity;
    private final Clock clock;

    private static final class Entry {
        final long deadline;
        final List<Badge> badges;
        Entry(long deadline, List<Badge> badges) {
            this.deadline = deadline;
            this.badges = badges;
        }
    }

    BadgeCache(int capacity, Clock monotonicClock) {
        this.capacity = capacity;
        clock = monotonicClock;
    }

    synchronized List<Badge> get(int account, long owner, long target, long nowSeconds) {
        String key = key(account, owner, target);
        Entry entry = entries.get(key);
        if (entry == null) return null;
        if (entry.deadline <= clock.milliseconds()) {
            entries.remove(key);
            return null;
        }
        return BadgeCodec.active(entry.badges, nowSeconds);
    }

    synchronized void put(int account, long owner, long target, List<Badge> badges) {
        long ttl = badges.isEmpty() ? 15000 : 60000;
        entries.put(key(account, owner, target), new Entry(clock.milliseconds() + ttl,
                BadgeCodec.active(badges, System.currentTimeMillis() / 1000L)));
        while (entries.size() > capacity) entries.remove(entries.keySet().iterator().next());
    }

    synchronized void clearAccount(int account) {
        Iterator<Map.Entry<String, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getKey().startsWith(account + ":")) iterator.remove();
        }
    }

    synchronized void clear() { entries.clear(); }

    private static String key(int account, long owner, long target) {
        return account + ":" + owner + ":" + target;
    }
}
