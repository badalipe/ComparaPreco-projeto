package com.quickprice.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import java.io.File
import java.util.concurrent.TimeUnit

/** Configuração única do Coil, partilhada por todas as Activities. */
class ComparaPrecoApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                .maxSizePercent(0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(cacheDir, "coil_product_images"))
                .maxSizeBytes(250L * 1024L * 1024L)
                .build()
        }
        // Antes o download de imagem podia ficar pendurado sem timeout.
        // 3s para conectar / 5s para ler: se a fonte travar, o Coil
        // desiste rápido e mostra o placeholder, em vez de travar a lista.
        .okHttpClient {
            okhttp3.OkHttpClient.Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        }
        .crossfade(220)
        .build()
}
