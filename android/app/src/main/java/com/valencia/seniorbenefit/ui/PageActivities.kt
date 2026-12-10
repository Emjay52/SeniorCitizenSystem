package com.valencia.seniorbenefit.ui

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.textfield.TextInputLayout
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.valencia.seniorbenefit.R
import com.valencia.seniorbenefit.data.Option
import com.valencia.seniorbenefit.data.Repository
import com.valencia.seniorbenefit.data.Result
import com.valencia.seniorbenefit.data.Session
import com.valencia.seniorbenefit.data.json
import com.valencia.seniorbenefit.data.str
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.Locale

/** Base for pages with a back arrow. */
abstract class PageActivity : AppCompatActivity() {
    protected fun setPage(title: String) {
        setContentView(R.layout.activity_page)
        setSupportActionBar(findViewById<MaterialToolbar>(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        this.title = title
    }
    override fun onSupportNavigateUp(): Boolean { finish(); return true }
}

fun pickDate(context: Context, current: String, onPick: (String) -> Unit) {
    val c = Calendar.getInstance()
    val parts = current.split("-").mapNotNull { it.toIntOrNull() }
    if (parts.size == 3) c.set(parts[0], parts[1] - 1, parts[2])
    DatePickerDialog(context, { _, y, m, d -> onPick(String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d)) },
        c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
}

fun pickOption(context: Context, title: String, options: List<Option>, onPick: (Option) -> Unit) {
    if (options.isEmpty()) { context.alert("There is nothing to choose yet for \"$title\". Add it first."); return }
    AlertDialog.Builder(context).setTitle(title)
        .setItems(options.map { it.label }.toTypedArray()) { _, i -> onPick(options[i]) }.show()
}

fun loadOptions(activity: Activity, vm: ApiViewModel, source: String) = vm.send("admin/options", json("type" to source))

fun parseOptions(result: Result.Success): List<Option> =
    Repository.gson.fromJson(result.data, Array<Option>::class.java)?.toList() ?: emptyList()

class FormActivity : PageActivity() {
    private val inputs = LinkedHashMap<Field, EditText>()
    private val values = HashMap<String, String>() // real value of picker fields
    private var pending: Field? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val form = Screens.forms[intent.getStringExtra("form")] ?: run { finish(); return }
        val prefill = JsonParser.parseString(intent.getStringExtra("prefill") ?: "{}").asJsonObject
        val recordId = intent.getIntExtra("id", 0)
        setPage(form.title)
        val content = findViewById<android.widget.FrameLayout>(R.id.content)
        LayoutInflater.from(this).inflate(R.layout.page, content)
        val box = findViewById<LinearLayout>(R.id.box)
        val vm = ViewModelProvider(this).get(ApiViewModel::class.java)
        pending = form.fields.firstOrNull { it.key == savedInstanceState?.getString("pending") }

        form.fields.forEachIndexed { index, field ->
            val layout = LayoutInflater.from(this).inflate(R.layout.field, box, false) as TextInputLayout
            val input = layout.findViewById<EditText>(R.id.input)
            input.id = 1000 + index // unique ids keep typed text on rotation
            layout.hint = field.label
            val start = savedInstanceState?.getString("v_" + field.key)
                ?: prefill.str(field.key).ifEmpty { field.default }
            values[field.key] = start
            input.setText(if (field.type == Type.REMOTE && start.isNotEmpty())
                savedInstanceState?.getString("l_" + field.key) ?: prefill.str("category").ifEmpty { "Selected (tap to change)" }
                else start)
            input.inputType = when (field.type) {
                Type.EMAIL -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                Type.PHONE -> InputType.TYPE_CLASS_PHONE
                Type.NUMBER -> InputType.TYPE_CLASS_NUMBER
                Type.DECIMAL -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                Type.PASSWORD -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                Type.MULTILINE -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            }
            if (field.key == "username") input.inputType = InputType.TYPE_CLASS_TEXT
            if (field.type == Type.PASSWORD) layout.endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            if (field.type == Type.DATE || field.type == Type.CHOICE || field.type == Type.REMOTE) {
                input.isFocusable = false
                input.inputType = InputType.TYPE_NULL
                input.setOnClickListener {
                    val set = { value: String, label: String -> values[field.key] = value; input.setText(label) }
                    when (field.type) {
                        Type.DATE -> pickDate(this, values[field.key] ?: "") { set(it, it) }
                        Type.CHOICE -> pickOption(this, field.label, field.choices.map { Option(it, it) }) { set(it.value, it.label) }
                        else -> { pending = field; loadOptions(this, vm, field.source) }
                    }
                }
            }
            inputs[field] = input
            box.addView(layout)
        }

        val buttonLabel = when (form.route) {
            "register" -> "Register"
            "admin/senior_add" -> "Register Senior Citizen"
            "me/cashout" -> "Submit Cash Out Request"
            "me/apply" -> "Submit Application"
            else -> "Save"
        }
        val save = box.button(buttonLabel) {
            val body = JsonObject()
            if (recordId > 0) body.addProperty("id", recordId)
            var missing: String? = null
            inputs.forEach { (field, input) ->
                val picker = field.type == Type.DATE || field.type == Type.CHOICE || field.type == Type.REMOTE
                val value = if (picker) values[field.key] ?: ""
                    else if (field.type == Type.PASSWORD) input.text.toString() else input.text.toString().trim()
                if (field.required && value.isEmpty() && missing == null) missing = field.label
                body.addProperty(field.key, value)
            }
            when {
                missing != null -> alert("Please fill in: $missing")
                form.confirm != null -> confirm(form.confirm) { vm.send(form.route, body) }
                else -> vm.send(form.route, body)
            }
        }

        vm.busy.observe(this, Observer {
            findViewById<View>(R.id.progress).visibility = if (it) View.VISIBLE else View.GONE
            save.isEnabled = !it
        })
        vm.sent.observe(this, Observer { event ->
            val success = event.take()?.let { handle(it) } ?: return@Observer
            if (vm.sentRoute == "admin/options") {
                val field = pending ?: return@Observer
                pickOption(this, field.label, parseOptions(success)) {
                    values[field.key] = it.value
                    inputs[field]?.setText(it.label)
                }
            } else {
                val msg = when (form.route) {
                    "register" -> "Registered. You can log in; an administrator will verify your record."
                    "forgot" -> "If the account has an email address, a code was sent to it."
                    "reset" -> "Password changed. Please log in."
                    else -> success.message.takeIf { it != "OK" } ?: "Saved."
                }
                NotificationHelper.show(this, if (form.route == "me/cashout") "Cash Out Receipt" else "System Update", msg)
                if (form.route == "me/cashout" || msg.contains("RECEIPT")) {
                    showReceiptDialog(msg) {
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                } else {
                    toast(msg)
                    setResult(Activity.RESULT_OK)
                    finish()
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pending", pending?.key)
        inputs.forEach { (field, input) ->
            if (field.type != Type.PASSWORD) outState.putString("v_" + field.key,
                if (field.type == Type.DATE || field.type == Type.CHOICE || field.type == Type.REMOTE) values[field.key]
                else input.text.toString())
            if (field.type == Type.REMOTE) outState.putString("l_" + field.key, input.text.toString())
        }
    }

    companion object {
        fun intent(context: Context, form: String, id: Int = 0, prefill: String = "{}"): Intent =
            Intent(context, FormActivity::class.java).putExtra("form", form).putExtra("id", id).putExtra("prefill", prefill)
    }
}

fun Activity.showReceiptDialog(receiptText: String, onDismiss: () -> Unit) {
    val view = layoutInflater.inflate(R.layout.dialog_receipt, null)
    val dialog = AlertDialog.Builder(this).setView(view).setCancelable(false).create()

    val lines = receiptText.split("\n")
    fun findVal(vararg keys: String): String {
        for (k in keys) {
            val line = lines.firstOrNull { it.contains(k, true) }
            if (line != null) {
                val parts = line.split(":")
                if (parts.size >= 2) return parts.subList(1, parts.size).joinToString(":").trim()
            }
        }
        return ""
    }

    val refNo = findVal("Ref")
    val amountStr = findVal("Amount")
    val remainingStr = findVal("Remaining")
    val methodStr = findVal("Payout", "Method")
    val recipientStr = findVal("Recipient")
    val statusStr = findVal("Status")

    if (refNo.isNotEmpty()) view.findViewById<TextView>(R.id.receipt_ref).text = if (refNo.startsWith("CO-")) "Ref: $refNo" else refNo
    if (amountStr.isNotEmpty()) view.findViewById<TextView>(R.id.receipt_amount).text = amountStr
    if (remainingStr.isNotEmpty()) view.findViewById<TextView>(R.id.receipt_remaining).text = "Remaining Balance: $remainingStr"
    if (methodStr.isNotEmpty()) view.findViewById<TextView>(R.id.receipt_method).text = methodStr
    if (recipientStr.isNotEmpty()) {
        val parts = recipientStr.split("(")
        view.findViewById<TextView>(R.id.receipt_recipient).text = parts[0].trim()
        if (parts.size > 1) {
            view.findViewById<TextView>(R.id.receipt_account).text = parts[1].replace(")", "").trim()
        }
    }
    if (statusStr.isNotEmpty()) {
        val stTv = view.findViewById<TextView>(R.id.receipt_status)
        stTv.text = statusStr
        bindBadgeStyle(stTv, statusStr)
    }

    view.findViewById<Button>(R.id.receipt_ok).setOnClickListener {
        dialog.dismiss()
        onDismiss()
    }
    dialog.show()
}

/** Shrinks a picked image to a small JPEG, base64 encoded. */
fun encodePhoto(context: Context, uri: Uri): String? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 800) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }?.let { bitmap ->
        val scale = minOf(1f, 400f / maxOf(bitmap.width, bitmap.height))
        val small = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
} catch (e: Exception) { null }

fun imagePickerIntent(): Intent = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)

/** Complete record view with the actions allowed for its status. */
class DetailActivity : PageActivity() {
    private lateinit var vm: ApiViewModel
    private var recordId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra("screen") ?: ""
        val screen = Screens.all[key] ?: run { finish(); return }
        recordId = intent.getIntExtra("id", 0)
        val status = intent.getStringExtra("badge") ?: ""
        val data = JsonParser.parseString(intent.getStringExtra("data") ?: "{}").asJsonObject
        val titleStr = intent.getStringExtra("title") ?: screen.title
        setPage(titleStr)
        LayoutInflater.from(this).inflate(R.layout.page, findViewById(R.id.content))
        val box = findViewById<LinearLayout>(R.id.box)
        vm = ViewModelProvider(this).get(ApiViewModel::class.java)

        val photo = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(120)).apply {
                gravity = android.view.Gravity.CENTER
                topMargin = dp(8)
                bottomMargin = dp(12)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        if (key == "my_history" && (titleStr.contains("Cash Out", true) || data.str("remarks").contains("Ref:", true))) {
            val refNo = data.str("remarks").substringAfter("Ref:").trim().ifEmpty { "CO-2026-${recordId}" }
            val amtStr = data.str("amount").replace("-", "").replace("+", "")
            val receiptStr = "OFFICIAL DIGITAL RECEIPT\n" +
                    "Ref No: $refNo\n" +
                    "Amount Cashed Out: PHP $amtStr\n" +
                    "Payout Method: ${data.str("method").ifEmpty { "Online Payout" }}\n" +
                    "Recipient: ${Session.name}\n" +
                    "Date: ${data.str("transaction_date")}\n" +
                    "Status: ${status.ifEmpty { "RELEASED" }}"
            showReceiptDialog(receiptStr) { finish() }
            return
        }

        if (key == "seniors") {
            box.addView(photo)
            val nameStr = "${data.str("first_name")} ${data.str("middle_name")} ${data.str("last_name")}".trim()
            if (nameStr.isNotEmpty()) {
                val nameView = TextView(this).apply {
                    text = nameStr
                    textSize = 22f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.primary))
                    gravity = android.view.Gravity.CENTER
                }
                box.addView(nameView)
            }
            if (status.isNotEmpty()) {
                val badgeView = TextView(this).apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(12), dp(4), dp(12), dp(4))
                }
                bindBadgeStyle(badgeView, status)
                val badgeWrapper = LinearLayout(this).apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(12))
                    addView(badgeView)
                }
                box.addView(badgeWrapper)
            }
        }

        val ignoredFields = setOf("photo", "password_hash", "reset_hash", "account_id", "senior_id", "reset_tries", "first_name", "middle_name", "last_name", "account_status")

        // Grouped professional sections
        val sections = listOf(
            Triple("Senior ID & Personal Details", listOf("id_type", "id_number", "birth_date", "age", "gender"), R.color.card_bg),
            Triple("Contact & Location", listOf("address", "barangay", "contact_number", "email"), R.color.card_bg),
            Triple("System & Verification", listOf("registration_date", "verified_at"), R.color.card_bg)
        )

        sections.forEach { (secTitle, secFields, _) ->
            val fieldsInSec = if (secTitle == "Senior ID & Personal Details") secFields else secFields.filter { data.str(it).isNotEmpty() }
            if (fieldsInSec.isNotEmpty()) {
                val card = com.google.android.material.card.MaterialCardView(this).apply {
                    radius = dp(12).toFloat()
                    cardElevation = dp(2).toFloat()
                    setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.white))
                    useCompatPadding = true
                }
                val secLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(16), dp(16), dp(16))
                }
                secLayout.text(secTitle, 15f, true).apply {
                    setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.secondary))
                    setPadding(0, 0, 0, dp(8))
                }
                fieldsInSec.forEach { fKey ->
                    val rawVal = data.str(fKey)
                    val valText = when {
                        fKey == "id_type" -> rawVal.ifEmpty { "OSCA Senior ID" }
                        else -> rawVal
                    }
                    if (valText.isNotEmpty()) {
                        val rowLayout = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, dp(4), 0, dp(4))
                        }
                        val lbl = TextView(this).apply {
                            text = when (fKey) {
                                "id_type" -> "Valid ID Type"
                                "id_number" -> "ID Number"
                                else -> pretty(fKey)
                            }
                            textSize = 13f
                            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        }
                        val valView = TextView(this).apply {
                            text = valText
                            textSize = 15f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_primary))
                            gravity = android.view.Gravity.END
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1.5f)
                        }
                        rowLayout.addView(lbl)
                        rowLayout.addView(valView)
                        secLayout.addView(rowLayout)
                    }
                }
                card.addView(secLayout)
                box.addView(card)
            }
        }

        // Fallback for any unmapped fields
        data.entrySet().filter { it.key !in ignoredFields && !sections.any { s -> s.second.contains(it.key) } }.forEach { (name, _) ->
            val value = data.str(name)
            if (value.isNotEmpty()) { box.text(pretty(name), 14f); box.text(value, 18f, true) }
        }

        // Beneficiary Status Layout (Figma Screenshot 3 style)
        if (key == "applications" || key == "my_status" || key == "app_history") {
            val currentStatus = status.ifEmpty { data.str("status") }.uppercase()
            val progName = data.str("program").ifEmpty { data.str("name").ifEmpty { "Senior Citizen Assistance Grant" } }

            // 1. Pale Green Summary Card
            val summaryCard = com.google.android.material.card.MaterialCardView(this).apply {
                radius = dp(16).toFloat()
                cardElevation = dp(0).toFloat()
                setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.pale_green))
                useCompatPadding = true
            }
            val summaryLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(20), dp(20), dp(20))
            }
            summaryLayout.text("FINANCIAL ASSISTANCE", 12f, true).apply {
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
            }
            summaryLayout.text(progName, 22f, true).apply {
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.primary))
                setPadding(0, dp(4), 0, dp(12))
            }
            val badgeView = TextView(this).apply {
                gravity = android.view.Gravity.CENTER
                setPadding(dp(12), dp(4), dp(12), dp(4))
            }
            bindBadgeStyle(badgeView, currentStatus)
            summaryLayout.addView(badgeView, LinearLayout.LayoutParams(-2, -2))
            summaryCard.addView(summaryLayout)
            box.addView(summaryCard)

            // Applicant & ID Details Card
            val idTypeStr = data.str("id_type").ifEmpty { "OSCA Senior ID" }
            val idNumStr = data.str("id_number")
            val benName = data.str("beneficiary")

            if (idNumStr.isNotEmpty() || benName.isNotEmpty()) {
                val appCard = com.google.android.material.card.MaterialCardView(this).apply {
                    radius = dp(14).toFloat()
                    cardElevation = dp(1).toFloat()
                    setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.white))
                    strokeColor = androidx.core.content.ContextCompat.getColor(context, R.color.border_light)
                    strokeWidth = dp(1)
                    useCompatPadding = true
                }
                val appLayout = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                }
                appLayout.text("APPLICANT & ID DETAILS", 12f, true).apply {
                    setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                    setPadding(0, 0, 0, dp(4))
                }
                if (benName.isNotEmpty()) {
                    appLayout.text("Applicant: $benName", 15f, true).apply {
                        setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_primary))
                    }
                }
                if (idNumStr.isNotEmpty()) {
                    appLayout.text("$idTypeStr: $idNumStr", 14f).apply {
                        setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                    }
                }
                appCard.addView(appLayout)
                box.addView(appCard)
            }

            // 2. Application Progress Header & Milestone Card
            box.text("Application progress", 18f, true).apply { setPadding(0, dp(12), 0, dp(8)) }

            val progressCard = com.google.android.material.card.MaterialCardView(this).apply {
                radius = dp(16).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.white))
                useCompatPadding = true
            }
            val progressLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }

            val isVerified = currentStatus in listOf("UNDER_VERIFICATION", "APPROVED", "RELEASED")
            val isApproved = currentStatus in listOf("APPROVED", "RELEASED")
            val isReleased = currentStatus == "RELEASED"

            val milestones = listOf(
                Triple("Application submitted", "The system received your application.", "Received" to true),
                Triple("Review and verification", if (isVerified) "Your eligibility was verified." else "Verification in progress.", if (isVerified) "Completed" else "In Progress"),
                Triple("Approval decision", if (isApproved) "Your application was approved." else "Decision pending.", if (isApproved) "Approved" else "Pending"),
                Triple("Scheduled for distribution", if (isReleased) "Distribution completed." else "Your payout has not been scheduled.", if (isReleased) "Completed" else "Pending")
            )

            milestones.forEachIndexed { idx, (mTitle, mDesc, mStatus) ->
                val statusText = if (mStatus is Pair<*, *>) mStatus.first.toString() else mStatus.toString()
                val isDone = if (mStatus is Pair<*, *>) mStatus.second as Boolean else (statusText == "Completed" || statusText == "Approved")

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, dp(8))
                }

                val iconView = TextView(this).apply {
                    text = if (isDone) "✓" else "⏱"
                    textSize = 16f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(androidx.core.content.ContextCompat.getColor(context, if (isDone) R.color.primary else R.color.warning))
                    background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_badge)?.mutate()?.apply {
                        setTint(androidx.core.content.ContextCompat.getColor(context, if (isDone) R.color.mint_pill else R.color.pale_amber))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(12) }
                }

                val textContent = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }
                textContent.text(mTitle, 15f, true).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_primary)) }
                textContent.text(mDesc, 12f).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary)) }

                val badge = TextView(this).apply {
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
                bindBadgeStyle(badge, statusText)

                row.addView(iconView)
                row.addView(textContent)
                row.addView(badge)
                progressLayout.addView(row)

                if (idx < milestones.size - 1) {
                    val divider = View(this).apply {
                        setBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.border_light))
                        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(44), dp(4), 0, dp(4)) }
                    }
                    progressLayout.addView(divider)
                }
            }
            progressCard.addView(progressLayout)
            box.addView(progressCard)

            // 3. Pale Amber Note Card
            val noteCard = com.google.android.material.card.MaterialCardView(this).apply {
                radius = dp(14).toFloat()
                cardElevation = dp(0).toFloat()
                setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.pale_amber))
                useCompatPadding = true
            }
            val noteLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            val noteIcon = TextView(this).apply {
                text = "ⓘ"
                textSize = 18f
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.amber_text))
                setPadding(0, 0, dp(12), 0)
            }
            val noteText = TextView(this).apply {
                text = if (isReleased) "Your distribution has been completed." else "Check here for your distribution schedule once it's available."
                textSize = 13f
                setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.amber_text))
            }
            noteLayout.addView(noteIcon)
            noteLayout.addView(noteText)
            noteCard.addView(noteLayout)
            box.addView(noteCard)
        }

        screen.actions.filter { it.showWhen.isEmpty() || status in it.showWhen }.forEach { action ->
            box.button(action.label) {
                when {
                    action.form != null -> startActivityForResult(
                        FormActivity.intent(this, action.form, recordId, data.toString()), REQUEST_FORM)
                    action.list != null -> startActivity(ListActivity.intent(this, action.list, recordId))
                    action.route == "admin/senior_photo" -> startActivityForResult(imagePickerIntent(), REQUEST_PHOTO)
                    action.confirm -> confirm("${action.label}?") {
                        if (action.route == "admin/cashout_release") {
                            ListFragment.releasedCashoutIds.add(recordId)
                        }
                        vm.send(action.route, json("id" to recordId))
                    }
                    else -> {
                        if (action.route == "admin/cashout_release") {
                            ListFragment.releasedCashoutIds.add(recordId)
                        }
                        vm.send(action.route, json("id" to recordId))
                    }
                }
            }
        }

        vm.busy.observe(this, Observer { findViewById<View>(R.id.progress).visibility = if (it) View.VISIBLE else View.GONE })
        vm.loaded.observe(this, Observer { result ->
            if (result is Result.Success) {
                decodePhoto(result.data?.asJsonObject?.str("photo") ?: "")?.let { photo.setImageBitmap(it) }
            }
        })
        vm.sent.observe(this, Observer { event ->
            val success = event.take()?.let { handle(it) } ?: return@Observer
            toast(success.message)
            NotificationHelper.show(this, "Status Updated", success.message)
            setResult(Activity.RESULT_OK)
            finish()
        })
        if (key == "seniors" && savedInstanceState == null) vm.load("admin/senior_get_photo", json("id" to recordId))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        if (requestCode == REQUEST_FORM) { setResult(Activity.RESULT_OK); finish() }
        if (requestCode == REQUEST_PHOTO) {
            val encoded = data?.data?.let { encodePhoto(this, it) }
            if (encoded == null) alert("Could not read that picture.")
            else vm.send("admin/senior_photo", json("id" to recordId, "photo" to encoded))
        }
    }

    companion object {
        private const val REQUEST_FORM = 1
        private const val REQUEST_PHOTO = 2
    }
}

/** Hosts a list on its own page (history, sub-menus). */
class ListActivity : PageActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent.getStringExtra("screen") ?: ""
        setPage(Screens.all[key]?.title ?: "")
        if (savedInstanceState == null) supportFragmentManager.beginTransaction()
            .replace(R.id.content, ListFragment.of(key, intent.getIntExtra("parent", 0))).commit()
    }

    companion object {
        fun intent(context: Context, screen: String, parent: Int = 0): Intent =
            Intent(context, ListActivity::class.java).putExtra("screen", screen).putExtra("parent", parent)
    }
}
