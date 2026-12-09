package com.valencia.seniorbenefit.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.valencia.seniorbenefit.BuildConfig
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Query
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Only the session token is kept on the phone (private storage, backup disabled). */
object Session {
    private lateinit var prefs: SharedPreferences
    fun init(context: Context) { prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE) }
    val token: String? get() = prefs.getString("token", null)
    val role: String get() = prefs.getString("role", "") ?: ""
    val name: String get() = prefs.getString("name", "") ?: ""
    val isAdmin: Boolean get() = role == "ADMIN"
    fun save(token: String, role: String, name: String) {
        prefs.edit().putString("token", token).putString("role", role).putString("name", name).apply()
    }
    fun clear() { prefs.edit().clear().apply() }
}

data class ApiResponse(val ok: Boolean = false, val message: String = "", val data: JsonElement? = null)
data class Item(val id: Int = 0, val title: String = "", val subtitle: String = "", val badge: String = "", val data: JsonObject = JsonObject())
data class Card(val label: String = "", val value: String = "")
data class QuickAction(val title: String = "", val subtitle: String = "", val route: String = "", val colorIndex: Int = 0)
data class TimelineStep(val title: String = "", val description: String = "", val time: String = "", val status: String = "", val isCompleted: Boolean = false)
data class Point(val label: String = "", val value: Float = 0f)
data class Chart(val title: String = "", val points: List<Point> = emptyList())
data class Section(val title: String = "", val items: List<Item> = emptyList())
data class Dashboard(
    val cards: List<Card> = emptyList(),
    val quickActions: List<QuickAction> = emptyList(),
    val charts: List<Chart> = emptyList(),
    val sections: List<Section> = emptyList(),
    val timeline: List<TimelineStep> = emptyList()
)
data class Option(val value: String = "", val label: String = "")
data class Report(val columns: List<String> = emptyList(), val rows: List<List<String>> = emptyList(), val summary: String = "")

interface ApiService {
    @POST("index.php")
    suspend fun call(@Query("route") route: String, @Body body: JsonObject): Response<ApiResponse>
}

sealed class Result {
    data class Success(val data: JsonElement?, val message: String) : Result()
    data class Failure(val message: String, val expired: Boolean = false) : Result()
}

object Repository {
    val gson = Gson()

    private val api: ApiService by lazy {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false) // never silently resend a payment
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                Session.token?.let { request.header("Authorization", "Bearer $it") }
                chain.proceed(request.build())
            }
            .build()
        Retrofit.Builder().baseUrl(BuildConfig.BASE_URL).client(client)
            .addConverterFactory(GsonConverterFactory.create(gson)).build()
            .create(ApiService::class.java)
    }

    suspend fun call(route: String, body: JsonObject = JsonObject()): Result = try {
        val response = api.call(route, body)
        val parsed: ApiResponse? = response.body() ?: response.errorBody()?.string()?.let {
            gson.fromJson(JsonParser.parseString(it), ApiResponse::class.java)
        }
        if (response.isSuccessful && parsed?.ok == true) {
            Result.Success(parsed.data, parsed.message)
        } else {
            val expired = response.code() == 401 && route != "login"
            Result.Failure(parsed?.message ?: "Server error (${response.code()})", expired)
        }
    } catch (e: IOException) {
        Result.Failure("Cannot reach the server. Check your internet connection. If you were saving, check the list before trying again.")
    } catch (e: RuntimeException) {
        Result.Failure("The server sent an unreadable reply.")
    }
}
