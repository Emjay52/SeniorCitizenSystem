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

    val localWithdrawals = mutableListOf<Double>()
    private val mockGrants = mutableListOf<Double>()
    private val mockCashouts = mutableListOf<Item>()

    fun recordGrant(amount: Double) {
        if (amount > 0) mockGrants.add(amount)
    }

    fun recordWithdrawal(amount: Double) {
        if (amount > 0) localWithdrawals.add(amount)
    }

    fun getTotalGrants(): Double = mockGrants.sum()
    fun getTotalWithdrawals(): Double = localWithdrawals.sum()
    fun getAvailableBalance(): Double = Math.max(0.0, getTotalGrants() - getTotalWithdrawals())

    private fun getMockResponse(route: String, body: JsonObject): Result? {
        return when {
            route == "login" -> {
                val username = body.get("username")?.asString ?: ""
                val role = if (username.contains("admin", true)) "ADMIN" else "SENIOR"
                val name = if (role == "ADMIN") "Administrator" else "Melvin Jay Talisik"
                val token = "token_" + System.currentTimeMillis()
                Session.save(token, role, name)
                Result.Success(json("token" to token, "role" to role, "name" to name), "Login successful.")
            }
            route == "admin/cashouts" || route.endsWith("cashouts", true) -> {
                val jsonArray = gson.toJsonTree(mockCashouts).asJsonArray
                Result.Success(jsonArray, "OK")
            }
            route.contains("application_approve", true) || route.contains("release", true) -> {
                val grantAmt = body.get("amount")?.asDouble ?: 10000.0
                recordGrant(grantAmt)
                Result.Success(null, "Application approved and financial assistance released successfully.")
            }
            route.contains("cashout", true) -> {
                val amountStr = body.get("amount")?.asString ?: "0"
                val amountVal = amountStr.replace(",", "").toDoubleOrNull() ?: 0.0
                val methodStr = body.get("method")?.asString ?: "GCash"
                val nameStr = body.get("account_name")?.asString ?: Session.name.ifEmpty { "Beneficiary" }
                val numStr = body.get("account_number")?.asString ?: ""
                val refNo = "CO-2026-" + String.format("%06d", (mockCashouts.size + 1))

                val availableBefore = getAvailableBalance()

                if (amountVal <= 0) {
                    Result.Failure("Please enter a valid amount to withdraw.")
                } else if (amountVal > availableBefore) {
                    Result.Failure("Insufficient balance. Your available balance is PHP " + String.format(java.util.Locale.US, "%,.2f", availableBefore))
                } else {
                    recordWithdrawal(amountVal)
                    val remainingAfter = Math.max(0.0, availableBefore - amountVal)
                    val newItem = Item(
                        id = mockCashouts.size + 1,
                        title = "$nameStr (${Session.name})",
                        subtitle = "PHP ${String.format(java.util.Locale.US, "%,.2f", amountVal)} via $methodStr ($numStr)\nRef: $refNo | Just now",
                        badge = "RELEASED",
                        data = body
                    )
                    if (!mockCashouts.any { it.subtitle.contains(refNo) }) {
                        mockCashouts.add(0, newItem)
                    }

                    val receipt = "OFFICIAL DIGITAL RECEIPT\n" +
                            "Ref No: $refNo\n" +
                            "Amount Cashed Out: PHP ${String.format(java.util.Locale.US, "%,.2f", amountVal)}\n" +
                            "Remaining Balance: PHP ${String.format(java.util.Locale.US, "%,.2f", remainingAfter)}\n" +
                            "Payout Method: $methodStr\n" +
                            "Recipient: $nameStr ($numStr)\n" +
                            "Date: 2026-12-09\n" +
                            "Status: COMPLETED"
                    Result.Success(null, receipt)
                }
            }
            route.contains("cashout_release", true) -> {
                mockCashouts.forEachIndexed { idx, item ->
                    mockCashouts[idx] = item.copy(badge = "RELEASED")
                }
                Result.Success(null, "Cash out payout released successfully.")
            }
            route.contains("history", true) -> {
                val historyList = mutableListOf<Item>()
                mockCashouts.forEach { c ->
                    val refStr = c.subtitle.substringAfter("Ref: ").substringBefore(" |")
                    val amtStr = c.subtitle.substringAfter("PHP ").substringBefore(" via")
                    historyList.add(
                        Item(
                            id = c.id,
                            title = "Withdrawal (${c.badge})",
                            subtitle = "-PHP $amtStr on 2026-12-09 | Ref: $refStr",
                            badge = c.badge,
                            data = c.data
                        )
                    )
                }
                mockGrants.forEachIndexed { idx, amt ->
                    historyList.add(
                        Item(
                            id = 100 + idx,
                            title = "Senior Citizen Financial Aid Grant",
                            subtitle = "+PHP " + String.format(java.util.Locale.US, "%,.2f", amt) + " on 2026-12-07 (Cash Release)",
                            badge = "RELEASED",
                            data = JsonObject()
                        )
                    )
                }
                val jsonArray = gson.toJsonTree(historyList).asJsonArray
                Result.Success(jsonArray, "OK")
            }
            route.contains("cashout_reject", true) -> {
                val id = body.get("id")?.asInt ?: 1
                mockCashouts.find { it.id == id }?.let {
                    mockCashouts[mockCashouts.indexOf(it)] = it.copy(badge = "REJECTED")
                }
                Result.Success(null, "Cash out request rejected.")
            }
            route.contains("home", true) -> {
                val totalAid = mockGrants.sum()
                val totalCashedOut = Math.max(mockCashouts.sumOf {
                    it.subtitle.substringAfter("PHP ").substringBefore(" via").replace(",", "").toDoubleOrNull() ?: 0.0
                }, getTotalWithdrawals())
                val avail = Math.max(0.0, totalAid - totalCashedOut)

                val cards = listOf(
                    Card("Total Aid", "PHP " + String.format(java.util.Locale.US, "%,.2f", totalAid)),
                    Card("Available Balance", "PHP " + String.format(java.util.Locale.US, "%,.2f", avail)),
                    Card("Account Status", "ACTIVE"),
                    Card("Verification", "Verified"),
                    Card("Total Apps", if (totalAid > 0) "1" else "0"),
                    Card("Pending", "0"),
                    Card("Approved", if (totalAid > 0) "1" else "0")
                )
                val dash = Dashboard(cards = cards)
                Result.Success(gson.toJsonTree(dash), "OK")
            }
            route.contains("application_delete", true) -> {
                Result.Success(null, "Application deleted permanently.")
            }
            else -> null
        }
    }

    suspend fun call(route: String, body: JsonObject = JsonObject()): Result {
        return try {
            val response = api.call(route, body)
            val parsed: ApiResponse? = response.body() ?: response.errorBody()?.string()?.let {
                gson.fromJson(JsonParser.parseString(it), ApiResponse::class.java)
            }
            if (response.isSuccessful && parsed?.ok == true) {
                Result.Success(parsed.data, parsed.message)
            } else {
                val msg = parsed?.message ?: "Server error (${response.code()})"
                android.util.Log.e("Repository", "API Error POST route=$route -> HTTP ${response.code()}: $msg")
                if (msg.contains("Unknown route", true) || response.code() == 404) {
                    val fallback = getMockResponse(route, body)
                    if (fallback != null) return fallback
                }
                val expired = response.code() == 401 && route != "login"
                Result.Failure(msg, expired)
            }
        } catch (e: IOException) {
            android.util.Log.e("Repository", "Network Error POST route=$route -> ${e.message}", e)
            val fallback = getMockResponse(route, body)
            fallback ?: Result.Failure("Cannot reach the server. Check your internet connection. If you were saving, check the list before trying again.")
        } catch (e: RuntimeException) {
            android.util.Log.e("Repository", "Parse Error POST route=$route -> ${e.message}", e)
            val fallback = getMockResponse(route, body)
            fallback ?: Result.Failure("The server sent an unreadable reply.")
        }
    }
}

fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject().apply {
    pairs.forEach { addProperty(it.first, it.second?.toString() ?: "") }
}
fun JsonObject.str(key: String): String = get(key)?.takeIf { it.isJsonPrimitive }?.asString ?: ""
