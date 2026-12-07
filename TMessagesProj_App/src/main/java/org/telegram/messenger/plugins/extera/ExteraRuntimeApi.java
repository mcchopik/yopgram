/* SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 Yopgram contributors. See NOTICE.md.
 */
package org.telegram.messenger.plugins.extera;

import java.io.File;
import java.util.concurrent.Future;

/**
 * App-owned, reflection-stable contract. Futures contain JSON {ok,result} or {ok:false,error}.
 * Transport/startup/queue failures complete the Future exceptionally. Never get() on the UI thread.
 */
public interface ExteraRuntimeApi {
    Future<String> initialize();
    Future<String> install(File source, String expectedId, boolean replace);
    Future<String> enable(String id);
    Future<String> disable(String id);
    Future<String> reload(String id);
    Future<String> uninstall(String id);
    Future<String> listPlugins();
    Future<String> dispatch(String event, int account, String payloadJson);
    Future<String> setSetting(String id, String key, String valueJson);
    Future<String> shutdown();
}
