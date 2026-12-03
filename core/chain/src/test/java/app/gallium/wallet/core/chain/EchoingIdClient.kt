package app.gallium.wallet.core.chain

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/**
 * An HTTP client for tests whose canned JSON-RPC replies carry a fixed id: each reply gets the id of the request it
 * answers, as a real node does (the client rejects a reply with another id).
 */
internal fun echoingIds(): OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
    val request = chain.request()
    val sent = Buffer().also { request.body?.writeTo(it) }.readUtf8()
    val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(sent)?.groupValues?.get(1)
    val response = chain.proceed(request)
    if (id == null) return@Interceptor response
    val text = response.body.string().replace(Regex("\"id\"\\s*:\\s*\\d+"), "\"id\":$id")
    response.newBuilder().body(text.toResponseBody(response.body.contentType())).build()
}).build()
