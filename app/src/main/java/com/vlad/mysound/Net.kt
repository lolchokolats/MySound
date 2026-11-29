package com.vlad.mysound

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

object Net {
    /** true, если активное подключение идёт через VPN */
    fun vpnActive(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** Один общий клиент: общий пул соединений и потоков (раньше на каждый запрос создавался новый). */
    private val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private var cachedKey: String? = null
    private var cached: OkHttpClient? = null

    /** Прокси: "host:port" (HTTP) или "socks5://host:port". Пусто = напрямую. При VPN — тоже напрямую. */
    @Synchronized
    fun client(ctx: Context, proxy: String): OkHttpClient {
        val p = proxy.trim().takeIf { it.isNotEmpty() && !vpnActive(ctx) } ?: ""
        if (p == cachedKey) cached?.let { return it }
        var c = base
        if (p.isNotEmpty()) {
            val socks = p.startsWith("socks5://")
            val hp = p.removePrefix("socks5://").removePrefix("http://")
            val port = hp.substringAfterLast(":").toIntOrNull()
            if (port != null) {
                val type = if (socks) Proxy.Type.SOCKS else Proxy.Type.HTTP
                c = base.newBuilder().proxy(Proxy(type, InetSocketAddress.createUnresolved(hp.substringBeforeLast(":"), port))).build()
            }
        }
        cachedKey = p; cached = c
        return c
    }
}

/** Сетевые сбои вроде «connection closed» — повторяем запрос до 3 раз. */
fun <T> withRetry(times: Int = 3, block: () -> T): T {
    var last: IOException? = null
    repeat(times) { n ->
        try { return block() } catch (e: IOException) {
            last = e
            Thread.sleep(400L * (n + 1))
        }
    }
    throw last!!
}

class OkDownloader(private val ctx: Context, private val proxy: () -> String) : Downloader() {
    override fun execute(request: NpRequest): NpResponse {
        val method = request.httpMethod()
        val data = request.dataToSend()
        val body = when {
            data != null -> data.toRequestBody()
            method == "POST" -> ByteArray(0).toRequestBody()
            else -> null
        }
        val rb = okhttp3.Request.Builder().url(request.url()).method(method, body)
            .header("User-Agent", UA)
        for ((k, vs) in request.headers()) {
            rb.removeHeader(k)
            vs.forEach { rb.addHeader(k, it) }
        }
        val req = rb.build()
        return withRetry {
            Net.client(ctx, proxy()).newCall(req).execute().use { r ->
                if (r.code == 429) throw ReCaptchaException("429", request.url())
                NpResponse(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
            }
        }
    }
}
