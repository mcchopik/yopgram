package org.telegram.messenger;

import android.os.SystemClock;

import org.telegram.tgnet.TLRPC;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Used only on the notifications queue, one instance per account. */
final class YopgramSpamFilter {
    private static final Pattern LINK = Pattern.compile("https?://|www\\.|t\\.me/|telegram\\.me/");
    private static final Pattern OFFER = Pattern.compile("розыгрыш|вы выиграли|заберите приз|быстрый заработок|бесплатный premium|free premium|claim your|you won|airdrop|guaranteed profit");
    private static final class Recent {
        int hash, id, count;
        long started;
    }
    private final Map<Long, Recent> recent = new LinkedHashMap<Long, Recent>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Recent> eldest) { return size() > 128; }
    };

    boolean skip(int account, MessageObject message) {
        if (!YopgramConfig.isEnabled(YopgramConfig.Option.ANTI_SPAM) || message == null || message.messageOwner == null
                || message.isOut() || message.isStoryPush || message.isStoryReactionPush || message.isOauthPush
                || message.messageOwner.action != null || !DialogObject.isUserDialog(message.getDialogId())) return false;
        long id = message.getDialogId();
        TLRPC.User user = MessagesController.getInstance(account).getUser(id);
        if (user == null || user.self || user.contact || user.mutual_contact || user.verified || user.support || id == 777000) return false;
        String body = message.messageOwner.message;
        if (body == null || body.length() < 10) return false;
        body = body.trim().toLowerCase(Locale.ROOT);
        if (LINK.matcher(body).find() && (user.scam || user.fake || OFFER.matcher(body).find())) return true;
        long now = SystemClock.elapsedRealtime();
        Recent item = recent.get(id);
        if (item == null || item.hash != body.hashCode() || now - item.started > 45_000) {
            item = new Recent();
            item.hash = body.hashCode();
            item.started = now;
            recent.put(id, item);
        }
        if (item.id != message.getId()) {
            item.id = message.getId();
            item.count++;
        }
        return item.count >= 3;
    }
}
