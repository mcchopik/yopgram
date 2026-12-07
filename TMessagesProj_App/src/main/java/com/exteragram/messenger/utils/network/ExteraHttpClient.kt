package com.exteragram.messenger.utils.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** HTTP transport for upstream's PyPI dependency installer. */
object ExteraHttpClient {
    val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
}
