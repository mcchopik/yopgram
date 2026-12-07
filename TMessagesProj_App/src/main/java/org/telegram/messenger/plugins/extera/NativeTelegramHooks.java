package org.telegram.messenger.plugins.extera;

import android.content.Intent;
import com.exteragram.messenger.plugins.PluginsController;
import com.exteragram.messenger.plugins.hooks.PluginsHooks;
import com.exteragram.messenger.utils.IntentsController;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;

/** Delegates to the imported controller, preserving Extera's hook names and result semantics. */
final class NativeTelegramHooks implements ExteraTelegramHooks.Bridge {
    private PluginsController controller() { return PluginsController.getInstance(); }
    @Override public TLObject beforeRequest(int account, TLObject request) {
        return controller().executePreRequestHook(request.getClass().getSimpleName(), account, request);
    }
    @Override public ExteraTelegramHooks.Response afterRequest(int account, String name, TLObject response, TLRPC.TL_error error) {
        PluginsHooks.PostRequestResult result = controller().executePostRequestHook(name, account, response, error);
        return new ExteraTelegramHooks.Response(result.getResponse(), result.getError());
    }
    @Override public TLRPC.Updates updates(int account, TLRPC.Updates updates) {
        return controller().executeUpdatesHook(updates.getClass().getSimpleName(), account, updates);
    }
    @Override public TLRPC.Update update(int account, TLRPC.Update update) {
        return controller().executeUpdateHook(update.getClass().getSimpleName(), account, update);
    }
    @Override public SendMessagesHelper.SendMessageParams send(int account, SendMessagesHelper.SendMessageParams params) {
        return controller().executeSendMessageHook(account, params);
    }
    @Override public boolean intent(Intent intent) { return IntentsController.handleIntent(intent); }
}
