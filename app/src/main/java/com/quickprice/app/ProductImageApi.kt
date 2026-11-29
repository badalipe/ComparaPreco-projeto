package com.quickprice.app

import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Path

data class ProductImageResponse(
    val ean: String,
    val imagem: String?,
    val fonte: String?,
    val cache: Boolean = false,
    val latencia_ms: Int = 0
)

interface ProductImageApi {
    @GET("api/product/{ean}")
    suspend fun getProduct(@Path("ean") ean: String): Response<ProductImageResponse>
}