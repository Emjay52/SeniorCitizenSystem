package com.valencia.seniorbenefit.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.material.button.MaterialButton
import com.google.gson.JsonObject
import com.valencia.seniorbenefit.R
import com.valencia.seniorbenefit.data.Repository
import com.valencia.seniorbenefit.data.Result
import com.valencia.seniorbenefit.data.Session
import com.valencia.seniorbenefit.data.str
import kotlinx.coroutines.launch

/** One-time wrapper so a result is not handled again after rotation. */
class Event(private val result: Result) {
    private var used = false
    fun take(): Result? = if (used) null else result.also { used = true }
}

/** load* = reading screens; send = actions that change data. */
class ApiViewModel : ViewModel() {
    val busy = MutableLiveData(false)
    val loaded = MutableLiveData<Result>()
    val sent = MutableLiveData<Event>()
    var sentRoute = ""
        private set
    private var loadNumber = 0

    fun load(route: String, body: JsonObject = JsonObject()) {
        val number = ++loadNumber
        busy.value = true
        viewModelScope.launch {
            val result = Repository.call(route, body)
            if (number == loadNumber) { loaded.value = result; busy.value = false }
        }
    }

    fun send(route: String, body: JsonObject = JsonObject()) {
        if (busy.value == true) return // blocks double taps
        busy.value = true
        sentRoute = route
        viewModelScope.launch {
            sent.value = Event(Repository.call(route, body))
            busy.value = false
        }
    }
}

fun pretty(key: String) = key.replace('_', ' ').capitalize()

fun Context.toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

fun Context.alert(message: String, onOk: (() -> Unit)? = null) {
    AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK") { _, _ -> onOk?.invoke() }.show()
}

fun Context.confirm(message: String, onYes: () -> Unit) {
    AlertDialog.Builder(this).setTitle("Please confirm").setMessage(message)
        .setPositiveButton("Yes") { _, _ -> onYes() }.setNegativeButton("Cancel", null).show()
}

fun Activity.goToLogin() {
    Session.clear()
    startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    finish()
}

/** Shows the error and returns null, or returns the success result. */
fun Activity.handle(result: Result): Result.Success? = when (result) {
    is Result.Success -> result
    is Result.Failure -> {
        if (result.expired) { toast(result.message); goToLogin() } else alert(result.message)
        null
    }
}

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun ViewGroup.text(value: String, size: Float = 17f, bold: Boolean = false): TextView = TextView(context).also {
    it.text = value
    it.textSize = size
    it.setTextColor(context.resources.getColor(if (bold) R.color.navy else R.color.text))
    if (bold) it.setTypeface(it.typeface, android.graphics.Typeface.BOLD)
    it.setPadding(0, context.dp(4), 0, context.dp(4))
    addView(it)
}

fun ViewGroup.button(label: String, onClick: (View) -> Unit): Button = MaterialButton(context).also {
    it.text = label
    it.textSize = 16f
    it.isAllCaps = false
    it.minHeight = context.dp(52)
    it.cornerRadius = context.dp(12)
    it.setOnClickListener(onClick)
    addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = context.dp(8)
    })
}

fun bindBadgeStyle(view: TextView, rawBadge: String) {
    val context = view.context
    val badge = rawBadge.uppercase().trim()
    if (badge.isEmpty()) {
        view.visibility = View.GONE
        return
    }
    view.visibility = View.VISIBLE

    val prettyBadge = when (badge) {
        "UNDER_VERIFICATION" -> "Under Verification"
        "RELEASED" -> "Released"
        "APPROVED" -> "Approved"
        "PENDING" -> "Pending"
        "REJECTED" -> "Rejected"
        "CANCELLED" -> "Cancelled"
        "ARCHIVED" -> "Archived"
        "ACTIVE" -> "Active"
        "INACTIVE" -> "Inactive"
        else -> badge.replace('_', ' ').lowercase().capitalize()
    }
    view.text = prettyBadge

    val (bgColor, textColor) = when (badge) {
        "APPROVED", "ACTIVE", "OPEN", "VERIFIED", "RELEASED" -> R.color.badge_active_bg to R.color.badge_active_text
        "PENDING", "UNDER_VERIFICATION" -> R.color.badge_pending_bg to R.color.badge_pending_text
        "REJECTED" -> R.color.badge_rejected_bg to R.color.badge_rejected_text
        "INACTIVE", "ARCHIVED", "CLOSED", "CANCELLED" -> R.color.badge_inactive_bg to R.color.badge_inactive_text
        else -> R.color.badge_pending_bg to R.color.badge_pending_text
    }

    val drawable = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_badge)?.mutate()
    drawable?.setTint(androidx.core.content.ContextCompat.getColor(context, bgColor))
    view.background = drawable
    view.setTextColor(androidx.core.content.ContextCompat.getColor(context, textColor))
}

fun formatName(last: String, first: String, middle: String?, formal: Boolean = true): String {
    val m = if (middle.isNullOrBlank()) "" else " ${middle.trim()}"
    return if (formal) {
        val l = last.trim()
        val f = first.trim()
        if (l.isEmpty() && f.isEmpty()) "" else "$l, $f$m".trim(',', ' ')
    } else {
        val f = first.trim()
        val l = last.trim()
        if (f.isEmpty() && l.isEmpty()) "" else "$f$m $l".trim()
    }
}

fun formatDate(dateStr: String): String = try {
    val parser = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    val formatter = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)
    val d = parser.parse(dateStr)
    if (d != null) formatter.format(d) else dateStr
} catch (e: Exception) { dateStr }

fun formatDateTime(dateTimeStr: String): String = try {
    val parser = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }
    val formatter = java.text.SimpleDateFormat("MMM d, yyyy, h:mm a", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("Asia/Manila")
    }
    val d = parser.parse(dateTimeStr)
    if (d != null) formatter.format(d) else dateTimeStr
} catch (e: Exception) { dateTimeStr }

fun bindQuickAction(parent: ViewGroup, action: com.valencia.seniorbenefit.data.QuickAction, onClick: () -> Unit) {
    val context = parent.context
    val view = android.view.LayoutInflater.from(context).inflate(R.layout.item_quick_action, parent, false)
    view.findViewById<TextView>(R.id.title).text = action.title
    view.findViewById<TextView>(R.id.subtitle).text = action.subtitle

    val accentBar = view.findViewById<View>(R.id.accent_bar)
    val barColorRes = when (action.colorIndex % 5) {
        0 -> R.color.qa_bar_1
        1 -> R.color.qa_bar_2
        2 -> R.color.qa_bar_3
        3 -> R.color.qa_bar_4
        else -> R.color.qa_bar_5
    }
    accentBar.setBackgroundColor(androidx.core.content.ContextCompat.getColor(context, barColorRes))
    view.findViewById<android.widget.ImageView>(R.id.icon).setColorFilter(androidx.core.content.ContextCompat.getColor(context, barColorRes))

    view.setOnClickListener { onClick() }
    parent.addView(view)
}

fun bindTimelineStep(parent: ViewGroup, step: com.valencia.seniorbenefit.data.TimelineStep, isLast: Boolean) {
    val context = parent.context
    val view = android.view.LayoutInflater.from(context).inflate(R.layout.item_timeline, parent, false)
    view.findViewById<TextView>(R.id.step_title).text = step.title
    view.findViewById<TextView>(R.id.step_desc).text = step.description
    view.findViewById<TextView>(R.id.step_time).text = step.time

    val badgeView = view.findViewById<TextView>(R.id.step_badge)
    bindBadgeStyle(badgeView, step.status)

    val verticalLine = view.findViewById<View>(R.id.vertical_line)
    verticalLine.visibility = if (isLast) View.GONE else View.VISIBLE

    parent.addView(view)
}

fun decodePhoto(base64: String): Bitmap? = if (base64.isEmpty()) null else try {
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
} catch (e: IllegalArgumentException) { null }
