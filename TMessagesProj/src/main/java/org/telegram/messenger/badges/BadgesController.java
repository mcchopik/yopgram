package org.telegram.messenger.badges;

import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;

import javax.net.ssl.HttpsURLConnection;

/**
 * Standalone badge service, constructed and called on the UI thread. Share one instance between
 * surfaces and close it when its owner is destroyed. Callbacks run on the UI thread; cancellation
 * suppresses callbacks. There is no automatic lookup, request, registration, polling, or retry.
 */
public final class BadgesController implements AutoCloseable, NotificationCenter.NotificationCenterDelegate {
    public interface Callback<T> {
        /** Exactly one of value/error is non-null. No raw response or exception is exposed. */
        void onResult(T value, BadgeError error);
    }

    public interface Cancellable { void cancel(); }

    private interface Work<T> { T run(BadgeHttpClient.Call call) throws IOException; }

    private final BadgeHttpClient http;
    private final List<BadgeRequestOption> options;
    private final Set<String> requestableIds;
    private final BadgeCache cache = new BadgeCache(128, SystemClock::elapsedRealtime);
    private final Set<Operation<?>> operations = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Integer, Operation<?>> requests = new ConcurrentHashMap<>();
    private final List<BadgePreferences.Subscription> subscriptions = new ArrayList<>();
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), runnable -> {
                Thread thread = new Thread(runnable, "YopgramBadges");
                thread.setDaemon(true);
                return thread;
            });
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "YopgramBadgeDeadline");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean closed;

    /** Supply the deployed HTTPS origin and an intentionally approved public request catalog. */
    public BadgesController(String httpsOrigin, List<BadgeRequestOption> availableBadges) {
        this(new BadgeHttpClient(httpsOrigin), availableBadges);
    }

    BadgesController(BadgeHttpClient http, List<BadgeRequestOption> availableBadges) {
        BadgePreferences.requireMainThread();
        if (availableBadges == null || availableBadges.size() > BadgeCodec.MAX_BADGES) {
            throw new IllegalArgumentException("Invalid badge catalog");
        }
        ArrayList<BadgeRequestOption> copy = new ArrayList<>();
        HashSet<String> ids = new HashSet<>();
        for (BadgeRequestOption option : availableBadges) {
            if (option == null || !ids.add(option.id)) throw new IllegalArgumentException("Invalid badge catalog");
            copy.add(option);
        }
        this.http = http;
        options = Collections.unmodifiableList(copy);
        requestableIds = Collections.unmodifiableSet(ids);
        executor.allowCoreThreadTimeOut(true);
        deadlines.setRemoveOnCancelPolicy(true);
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            final int localAccount = account;
            subscriptions.add(BadgePreferences.observe(account, () -> {
                cache.clearAccount(localAccount);
                if (!isBadgeDisplayEnabled(localAccount)) {
                    for (Operation<?> operation : operations) {
                        if (operation.account == localAccount && operation.display) {
                            operation.abort(BadgeError.DISPLAY_DISABLED);
                        }
                    }
                }
            }));
            NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.appDidLogout);
        }
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.activeAccountChanged);
    }

    public List<BadgeRequestOption> getAvailableBadges() { return options; }

    /** Local display only. Defaults to true; never changes the public Worker record. */
    public boolean isBadgeDisplayEnabled(int account) {
        return BadgePreferences.isBadgeDisplayEnabled(account);
    }

    /** Fetches only public data and refuses network/cache delivery while local display is disabled. */
    public Cancellable lookup(int account, long telegramUserId, Callback<List<Badge>> callback) {
        BadgePreferences.requireMainThread();
        long owner = BadgePreferences.owner(account);
        List<Badge> cached = cache.get(account, owner, telegramUserId, System.currentTimeMillis() / 1000L);
        Operation<List<Badge>> operation = new Operation<>(account, owner, true, callback, badges -> {
            List<Badge> active = BadgeCodec.active(badges, System.currentTimeMillis() / 1000L);
            if (cached == null) cache.put(account, owner, telegramUserId, active);
            return active;
        });
        if (!Badge.isValidUserId(telegramUserId)) operation.finish(null, BadgeError.INVALID_INPUT);
        else if (owner == 0) operation.finish(null, BadgeError.SIGN_IN_REQUIRED);
        else if (!isBadgeDisplayEnabled(account)) operation.finish(null, BadgeError.DISPLAY_DISABLED);
        else if (cached != null) operation.finish(cached, null);
        else start(operation, call -> http.lookup(telegramUserId, call));
        return operation;
    }

    /**
     * Call ONLY from an explicit request UI confirmation. The target is derived internally from
     * the currently selected, signed-in account; callers cannot supply a request target ID.
     * The local check is not server-side identity proof. No Telegram credentials are accessed.
     */
    public Cancellable submitRequestForCurrentAccount(int account, String badgeId,
                                                     Callback<BadgeRequestReceipt> callback) {
        BadgePreferences.requireMainThread();
        long owner = BadgePreferences.owner(account);
        Operation<BadgeRequestReceipt> operation = new Operation<>(account, owner, false, callback, value -> value);
        if (!requestableIds.contains(badgeId)) operation.finish(null, BadgeError.INVALID_INPUT);
        else if (owner == 0) operation.finish(null, BadgeError.SIGN_IN_REQUIRED);
        else if (UserConfig.selectedAccount != account) operation.finish(null, BadgeError.ACCOUNT_CHANGED);
        else if (closed) operation.finish(null, BadgeError.CLOSED);
        else if (requests.putIfAbsent(account, operation) != null) operation.finish(null, BadgeError.BUSY);
        else start(operation, call -> http.request(owner, badgeId, call));
        return operation;
    }

    /** Invalidates only this instance's private memory. Does not write to the Worker. */
    public void clearAccountCache(int account) {
        BadgePreferences.requireMainThread();
        BadgePreferences.owner(account); // Validate the slot, including signed-out slots.
        cache.clearAccount(account);
    }

    private <T> void start(Operation<T> operation, Work<T> work) {
        if (closed) {
            operation.finish(null, BadgeError.CLOSED);
            return;
        }
        operations.add(operation);
        try {
            operation.timeout = deadlines.schedule(() -> operation.abort(BadgeError.TIMEOUT),
                    BadgeHttpClient.CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            operation.future = executor.submit(() -> {
                try {
                    operation.check();
                    T result = work.run(operation);
                    operation.check();
                    operation.finish(result, null);
                } catch (BadgeHttpClient.Failure exception) {
                    operation.finish(null, exception.error);
                } catch (SocketTimeoutException exception) {
                    operation.finish(null, BadgeError.TIMEOUT);
                } catch (IOException exception) {
                    operation.finish(null, BadgeError.NETWORK);
                } catch (RuntimeException exception) {
                    // No URLs, account identifiers, raw responses, or exceptions are logged.
                    operation.finish(null, BadgeError.INVALID_RESPONSE);
                }
            });
            if (operation.done.get()) operation.stopTransport();
        } catch (RejectedExecutionException exception) {
            operation.finish(null, BadgeError.BUSY);
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.appDidLogout) {
            cache.clearAccount(account);
            for (Operation<?> operation : operations) {
                if (operation.account == account) operation.abort(BadgeError.ACCOUNT_CHANGED);
            }
        } else if (id == NotificationCenter.activeAccountChanged) {
            for (Operation<?> operation : operations) {
                if (!operation.display && operation.account != UserConfig.selectedAccount) {
                    operation.abort(BadgeError.ACCOUNT_CHANGED);
                }
            }
        }
    }

    @Override
    public void close() {
        BadgePreferences.requireMainThread();
        if (closed) return;
        closed = true;
        for (Operation<?> operation : operations) operation.cancel();
        for (BadgePreferences.Subscription subscription : subscriptions) subscription.close();
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.appDidLogout);
        }
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.activeAccountChanged);
        cache.clear();
        executor.shutdownNow();
        deadlines.shutdownNow();
    }

    private final class Operation<T> implements Cancellable, BadgeHttpClient.Call {
        final int account;
        final long owner;
        final boolean display;
        final Callback<T> callback;
        final UnaryOperator<T> prepare;
        final AtomicBoolean done = new AtomicBoolean();
        final long deadline = SystemClock.elapsedRealtime() + BadgeHttpClient.CALL_TIMEOUT_MS;
        volatile boolean cancelled;
        volatile Future<?> future;
        volatile ScheduledFuture<?> timeout;
        volatile HttpsURLConnection connection;

        Operation(int account, long owner, boolean display, Callback<T> callback, UnaryOperator<T> prepare) {
            if (callback == null) throw new IllegalArgumentException("A callback is required");
            this.account = account;
            this.owner = owner;
            this.display = display;
            this.callback = callback;
            this.prepare = prepare;
        }

        private BadgeError guard() {
            if (closed) return BadgeError.CLOSED;
            if (owner == 0) return BadgeError.SIGN_IN_REQUIRED;
            if (BadgePreferences.owner(account) != owner
                    || (!display && UserConfig.selectedAccount != account)) return BadgeError.ACCOUNT_CHANGED;
            if (display && !isBadgeDisplayEnabled(account)) return BadgeError.DISPLAY_DISABLED;
            return null;
        }

        @Override
        public void check() throws IOException {
            if (done.get() || cancelled) throw new IOException("Cancelled badge operation");
            if (SystemClock.elapsedRealtime() >= deadline) throw new BadgeHttpClient.Failure(BadgeError.TIMEOUT);
            BadgeError error = guard();
            if (error != null) throw new BadgeHttpClient.Failure(error);
        }

        @Override
        public void attach(HttpsURLConnection connection) throws IOException {
            this.connection = connection;
            check();
        }

        @Override
        public void beforeWrite() throws IOException { check(); }

        void finish(T value, BadgeError error) {
            if (!done.compareAndSet(false, true)) return;
            operations.remove(this);
            requests.remove(account, this);
            ScheduledFuture<?> timer = timeout;
            if (timer != null) timer.cancel(false);
            AndroidUtilities.runOnUIThread(() -> {
                if (cancelled) return;
                BadgeError deliveryError = error == null ? guard() : error;
                callback.onResult(deliveryError == null ? prepare.apply(value) : null, deliveryError);
            });
        }

        void abort(BadgeError error) {
            finish(null, error);
            stopTransport();
        }

        void stopTransport() {
            Future<?> task = future;
            if (task != null) {
                task.cancel(true);
                if (task instanceof Runnable) executor.remove((Runnable) task);
            }
            HttpsURLConnection active = connection;
            if (active != null) active.disconnect();
        }

        @Override
        public void cancel() {
            cancelled = true;
            finish(null, BadgeError.CLOSED);
            stopTransport();
        }
    }
}
