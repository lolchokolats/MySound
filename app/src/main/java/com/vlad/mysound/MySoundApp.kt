package com.vlad.mysound

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy

class MySoundApp : Application(), ImageLoaderFactory {
    companion object { lateinit var ctx: Context }

    override fun onCreate() {
        super.onCreate()
        ctx = applicationContext
        val prefs = getSharedPreferences("s", 0)
        org.schabi.newpipe.extractor.NewPipe.init(OkDownloader(applicationContext) { prefs.getString("proxy", "") ?: "" })
        Accounts.init(this)
    }

    /** Обложки: общий кэш в памяти (20%) и на диске (150 МБ), лёгкий crossfade, RGB565 где можно. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Net.client(this, getSharedPreferences("s", 0).getString("proxy", "") ?: "") }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(150L * 1024 * 1024).build() }
        .respectCacheHeaders(false)
        .diskCachePolicy(CachePolicy.ENABLED)
        .crossfade(120)
        .allowRgb565(true)
        .build()
}
