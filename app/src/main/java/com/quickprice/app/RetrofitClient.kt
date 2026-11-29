package com.quickprice.app

import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object RetrofitClient {
    // URL do backend - configurável via SharedPreferences ("backend_url")
    // Default: null (usa busca local)
    var baseUrl: String? = null

    private val okHttp = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    val productImageApi: ProductImageApi? by lazy {
        val url = baseUrl ?: return@lazy null
        try {
            Retrofit.Builder()
                .baseUrl(url.trimEnd('/') + "/")
                .client(okHttp)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(ProductImageApi::class.java)
        } catch (e: Exception) {
            null
        }
    }
}