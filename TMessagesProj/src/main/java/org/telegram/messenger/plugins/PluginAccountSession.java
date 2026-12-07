/* SPDX-License-Identifier: GPL-2.0-or-later */
package org.telegram.messenger.plugins;

import java.io.Closeable;
import java.io.IOException;

/** Owned exclusively by the controller's serial executor. Publish only a fully restored manager. */
final class PluginAccountSession<T extends Closeable> implements Closeable {
    interface Factory<T> {
        T create(int account) throws IOException;
        void restore(T manager) throws IOException;
    }

    private T manager;
    private int account = -1;
    private long userId;

    T bind(int nextAccount, long nextUserId, Factory<T> factory) throws IOException {
        if (manager != null && nextAccount >= 0 && nextUserId != 0
                && account == nextAccount && userId == nextUserId) {
            return manager;
        }
        close();
        if (nextAccount >= 0 && nextUserId != 0) {
            manager = factory.create(nextAccount);
            try {
                factory.restore(manager);
            } catch (IOException | RuntimeException | Error failure) {
                try { close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
            account = nextAccount;
            userId = nextUserId;
        }
        return manager;
    }

    T require(int expectedAccount, long expectedUserId) {
        if (manager == null || account != expectedAccount || userId != expectedUserId) {
            throw new IllegalStateException("The plugin account changed; refresh and try again");
        }
        return manager;
    }

    @Override
    public void close() throws IOException {
        account = -1;
        userId = 0;
        if (manager != null) {
            // A failed close must prevent creating a second native manager. Retain it for retry.
            manager.close();
            manager = null;
        }
    }
}
