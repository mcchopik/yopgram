package org.telegram.messenger.plugins.extera;

import android.content.Intent;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

/** Main-module hooks; the app module registers the original Extera engine after SDK startup. */
public final class ExteraTelegramHooks {
    public interface Bridge {
        TLObject beforeRequest(int account, TLObject request);
        Response afterRequest(int account, String name, TLObject response, TLRPC.TL_error error);
        TLRPC.Updates updates(int account, TLRPC.Updates updates);
        TLRPC.Update update(int account, TLRPC.Update update);
        SendMessagesHelper.SendMessageParams send(int account, SendMessagesHelper.SendMessageParams params);
        boolean intent(Intent intent);
    }
    public static final class Response {
        public final TLObject response;
        public final TLRPC.TL_error error;
        public Response(TLObject response, TLRPC.TL_error error) { this.response = response; this.error = error; }
    }
    private static volatile Bridge bridge;
    private ExteraTelegramHooks() { }
    public static void register(Bridge value) { bridge = value; }
    public static TLObject beforeRequest(int account, TLObject request) {
        Bridge current = bridge;
        try { return current == null ? request : current.beforeRequest(account, request); }
        catch (Exception | LinkageError error) { FileLog.e(error); return request; }
    }
    public static Response afterRequest(int account, String name, TLObject response, TLRPC.TL_error error) {
        Bridge current = bridge;
        try { return current == null ? new Response(response, error) : current.afterRequest(account, name, response, error); }
        catch (Exception | LinkageError failure) { FileLog.e(failure); return new Response(response, error); }
    }
    public static TLRPC.Updates updates(int account, TLRPC.Updates updates) {
        Bridge current = bridge;
        try { return current == null ? updates : current.updates(account, updates); }
        catch (Exception | LinkageError error) { FileLog.e(error); return updates; }
    }
    public static TLRPC.Update update(int account, TLRPC.Update update) {
        Bridge current = bridge;
        try { return current == null ? update : current.update(account, update); }
        catch (Exception | LinkageError error) { FileLog.e(error); return update; }
    }
    public static SendMessagesHelper.SendMessageParams send(int account, SendMessagesHelper.SendMessageParams params) {
        Bridge current = bridge;
        try { return current == null ? params : current.send(account, params); }
        catch (Exception | LinkageError error) { FileLog.e(error); return params; }
    }
    public static boolean intent(Intent intent) {
        Bridge current = bridge;
        try { return current != null && current.intent(intent); }
        catch (Exception | LinkageError error) { FileLog.e(error); return false; }
    }
}
