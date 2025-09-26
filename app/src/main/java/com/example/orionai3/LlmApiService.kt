package com.example.orionai3 // Must match your folder name

import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

// Updated data classes for Gemini API with image support
data class GeminiRequest(val contents: List<Content>)
data class Content(val parts: List<Part>)

// Updated Part class to support both text and image data
data class Part(
    val text: String? = null,
    val inlineData: InlineData? = null
)

data class InlineData(
    val mimeType: String,
    val data: String // Base64 encoded image data
)

data class GeminiResponse(val candidates: List<Candidate>?, val promptFeedback: PromptFeedback?)
data class Candidate(val content: Content)
data class PromptFeedback(val blockReason: String?, val safetyRatings: List<SafetyRating>?)
data class SafetyRating(val category: String, val probability: String)

// --- API Service Interface ---
interface LlmApiService {
    // Use gemini-2.5-flash model endpoint (supports vision)
    @POST("v1beta/models/gemini-2.5-flash:generateContent")
    suspend fun generateContent(
        @Header("x-goog-api-key") apiKey: String,
        @Body request: GeminiRequest
    ): GeminiResponse

    // Alternative endpoint for pro vision model if needed
    @POST("v1beta/models/gemini-1.5-pro:generateContent")
    suspend fun generateContentWithVision(
        @Header("x-goog-api-key") apiKey: String,
        @Body request: GeminiRequest
    ): GeminiResponse
}

// --- Retrofit Client ---
object RetrofitClient {
    private const val BASE_URL = "https://generativelanguage.googleapis.com/"

    val instance: LlmApiService by lazy {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(90, TimeUnit.SECONDS) // Increased timeout
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS) // Overall call timeout
            .retryOnConnectionFailure(true) // Enable retry on connection failure
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val originalRequest = chain.request()
                val request = originalRequest.newBuilder()
                    .addHeader("User-Agent", "OrionAI-Android/1.0")
                    .addHeader("Accept", "application/json")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Connection", "keep-alive")
                    .build()

                try {
                    chain.proceed(request)
                } catch (e: Exception) {
                    android.util.Log.e("RetrofitClient", "Network request failed: ${e.message}")
                    throw e
                }
            }
            .addInterceptor { chain ->
                // Logging interceptor for debugging
                val request = chain.request()
                android.util.Log.d("RetrofitClient", "Making request to: ${request.url}")
                val response = chain.proceed(request)
                android.util.Log.d("RetrofitClient", "Response code: ${response.code}")
                response
            }
            .build()

        val retrofit = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .addConverterFactory(GsonConverterFactory.create())
            .client(okHttpClient)
            .build()

        retrofit.create(LlmApiService::class.java)
    }
}