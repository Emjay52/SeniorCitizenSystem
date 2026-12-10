package com.valencia.seniorbenefit.ui

/** Declarative definitions of every list and form screen. */
enum class Type { TEXT, EMAIL, PHONE, NUMBER, DECIMAL, MULTILINE, PASSWORD, DATE, CHOICE, REMOTE }

class Field(
    val key: String, val label: String, val type: Type = Type.TEXT, val required: Boolean = true,
    val choices: List<String> = emptyList(), val source: String = "", val default: String = ""
)

class Form(val title: String, val route: String, val fields: List<Field>, val confirm: String? = null)

/** Button on a record. form != null opens a form; list != null opens a sub-list; otherwise sends the id. */
class Action(
    val label: String, val route: String = "", val form: String? = null, val list: String? = null,
    val confirm: Boolean = true, val showWhen: List<String> = emptyList()
)

class Screen(
    val title: String, val route: String, val add: String? = null, val addLabel: String = "",
    val actions: List<Action> = emptyList(), val filterKey: String = "", val filterSource: String = "",
    val filterChoices: List<String> = emptyList()
)

object Screens {
    private val password = Field("password", "Password (8+ characters, letters and numbers)", Type.PASSWORD)
    private val newPassword = Field("new_password", "New password (8+ characters, letters and numbers)", Type.PASSWORD)
    private val remarks = Field("remarks", "Remarks / reason", Type.MULTILINE)
    private val person = listOf(
        Field("id_type", "Valid ID Type", Type.CHOICE, choices = listOf("OSCA Senior ID", "National ID (PhilSys)", "Barangay ID", "Voter's ID", "Passport")),
        Field("id_number", "ID Number"), Field("first_name", "First name"),
        Field("middle_name", "Middle name", required = false), Field("last_name", "Last name"),
        Field("birth_date", "Date of birth", Type.DATE),
        Field("gender", "Gender", Type.CHOICE, choices = listOf("Female", "Male")),
        Field("address", "Complete address", Type.MULTILINE), Field("barangay", "Barangay"),
        Field("contact_number", "Contact number", Type.PHONE), Field("email", "Email (optional)", Type.EMAIL, false)
    )
    private val active = Field("active", "Active (1 = yes, 0 = no)", Type.CHOICE, choices = listOf("1", "0"), default = "1")

    val forms: Map<String, Form> = mapOf(
        "register" to Form("Senior citizen registration", "register", person + password),
        "forgot" to Form("Forgot password", "forgot", listOf(Field("username", "Username, email or Senior ID number"))),
        "reset" to Form("Reset password", "reset", listOf(Field("username", "Username, email or Senior ID number"),
            Field("code", "6-digit code from email", Type.NUMBER), newPassword)),
        "password" to Form("Change password", "password",
            listOf(Field("current_password", "Current password", Type.PASSWORD), newPassword)),
        "profile" to Form("Update my contact details", "me/update_profile", listOf(
            Field("address", "Complete address", Type.MULTILINE), Field("contact_number", "Contact number", Type.PHONE),
            Field("email", "Email (optional)", Type.EMAIL, false))),
        "senior_add" to Form("Add senior citizen", "admin/senior_add", person + password),
        "senior_edit" to Form("Edit senior citizen", "admin/senior_edit", person),
        "senior_password" to Form("Reset senior password", "admin/senior_reset_password", listOf(newPassword)),
        "application_add" to Form("New beneficiary application", "admin/application_add", listOf(
            Field("senior_id", "Senior citizen", Type.REMOTE, source = "seniors"),
            Field("program_id", "Program", Type.REMOTE, source = "programs"))),
        "approve" to Form("Approve application", "admin/application_approve", listOf(remarks), "Approve this application?"),
        "reject" to Form("Reject application", "admin/application_reject", listOf(remarks), "Reject this application?"),
        "release" to Form("Record distribution", "admin/release", listOf(
            Field("method", "Distribution method", Type.CHOICE, choices = listOf("Cash", "Check", "Bank Transfer", "E-Wallet")),
            Field("transaction_date", "Transaction date", Type.DATE),
            Field("remarks", "Remarks", Type.MULTILINE, false)),
            "Record this payment? Check the beneficiary and amount first."),
        "void" to Form("Void transaction", "admin/transaction_void", listOf(remarks), "Void this transaction?"),
        "cash_out" to Form("Withdraw Funds", "me/cashout", listOf(
            Field("amount", "Amount to Withdraw (PHP)", Type.DECIMAL),
            Field("method", "Payout Method", Type.CHOICE, choices = listOf("GCash", "Maya", "Bank Transfer", "ATM / Card Claim")),
            Field("account_name", "Account Name / Recipient Name"),
            Field("account_number", "Account / Mobile Number"),
            Field("notes", "Notes (Optional)", Type.MULTILINE, false)
        ), "Confirm and submit this withdrawal request?"),
        "program" to Form("Assistance program", "admin/program_save", listOf(
            Field("name", "Program name (include the period)"), Field("amount", "Assistance amount (PHP)", Type.DECIMAL),
            Field("requirements", "Eligibility requirements", Type.MULTILINE, false),
            Field("min_age", "Minimum age", Type.NUMBER, default = "60"),
            Field("start_date", "Application start", Type.DATE), Field("end_date", "Application end", Type.DATE),
            Field("status", "Status", Type.CHOICE, choices = listOf("OPEN", "CLOSED"), default = "OPEN"))),
        "category" to Form("Discount category", "admin/category_save",
            listOf(Field("name", "Category name"), Field("description", "Description", Type.MULTILINE, false))),
        "discount" to Form("Discount", "admin/discount_save", listOf(
            Field("category_id", "Category", Type.REMOTE, source = "categories"), Field("title", "Title"),
            Field("percentage", "Percentage", Type.DECIMAL), Field("details", "Details", Type.MULTILINE, false),
            Field("legal_basis", "Legal basis", required = false), active)),
        "establishment" to Form("Participating establishment", "admin/establishment_save", listOf(
            Field("name", "Name"), Field("address", "Address", required = false),
            Field("contact", "Contact", Type.PHONE, false), active)),
        "discount_record" to Form("Record a discount", "admin/discount_record_add", listOf(
            Field("senior_id", "Senior citizen", Type.REMOTE, source = "seniors"),
            Field("discount_id", "Discount", Type.REMOTE, source = "discounts"),
            Field("establishment_id", "Establishment", Type.REMOTE, source = "establishments"),
            Field("record_date", "Date", Type.DATE),
            Field("gross_amount", "Amount before discount (VAT-exclusive if exempt)", Type.DECIMAL),
            Field("reference_no", "Receipt number"), Field("remarks", "Remarks", Type.MULTILINE, false))),
        "announce" to Form("New announcement", "admin/announce",
            listOf(Field("title", "Title"), Field("message", "Message", Type.MULTILINE)), "Send to all senior citizens?"),
        "admin_add" to Form("Add administrator", "admin/admin_add",
            listOf(Field("full_name", "Full name"), Field("username", "Username"), Field("email", "Email", Type.EMAIL), password)),
        "apply_form" to Form("Apply for Assistance", "me/apply", listOf(
            Field("purpose", "Purpose / Reason for Assistance", Type.MULTILINE),
            Field("contact_number", "Contact Number for Updates", Type.PHONE),
            Field("additional_notes", "Additional Notes (Optional)", Type.MULTILINE, false)
        ), "Submit this assistance application?")
    )

    private val seniorActions = listOf(
        Action("Edit", form = "senior_edit"),
        Action("Verify and activate", "admin/senior_verify", showWhen = listOf("PENDING", "INACTIVE")),
        Action("Deactivate", "admin/senior_deactivate", showWhen = listOf("ACTIVE")),
        Action("Archive", "admin/senior_archive", showWhen = listOf("PENDING", "ACTIVE", "INACTIVE")),
        Action("Reset password", form = "senior_password"),
        Action("Change photo", "admin/senior_photo")
    )
    private val archivedSeniorActions = listOf(
        Action("Restore", "admin/senior_restore", showWhen = listOf("ARCHIVED")),
        Action("DELETE PERMANENTLY", "admin/senior_delete", confirm = false, showWhen = listOf("ARCHIVED"))
    )
    private val open = listOf("PENDING", "UNDER_VERIFICATION")

    val all: Map<String, Screen> = mapOf(
        "seniors" to Screen("Senior citizens", "admin/seniors", "senior_add", "Add senior citizen", seniorActions,
            filterKey = "barangay", filterSource = "barangays"),
        "archived_seniors" to Screen("Archived senior citizens", "admin/seniors", actions = archivedSeniorActions,
            filterKey = "barangay", filterSource = "barangays"),
        "applications" to Screen("Applications", "admin/applications", "application_add", "New application", listOf(
            Action("Start verification", "admin/application_verify", showWhen = listOf("PENDING")),
            Action("Approve", form = "approve", showWhen = open),
            Action("Reject", form = "reject", showWhen = open + "APPROVED"),
            Action("Record financial distribution", form = "release", showWhen = listOf("APPROVED")),
            Action("Cancel application", "admin/application_cancel", confirm = true, showWhen = open + "REJECTED"),
            Action("DELETE PERMANENTLY", "admin/application_delete", confirm = false, showWhen = listOf("CANCELLED", "REJECTED"))),
            filterKey = "status", filterChoices = open + listOf("APPROVED", "REJECTED", "RELEASED", "CANCELLED")),
        "app_history" to Screen("Application history", "admin/application_history"),
        "programs" to Screen("Assistance programs", "admin/programs", "program", "Create program",
            listOf(Action("Edit", form = "program"), Action("Beneficiary list", list = "beneficiaries"))),
        "beneficiaries" to Screen("Beneficiaries", "admin/program_beneficiaries"),
        "transactions" to Screen("Transactions", "admin/transactions",
            actions = listOf(Action("Void transaction", form = "void", showWhen = listOf("RELEASED")))),
        "cashouts" to Screen("Cash Out Requests", "admin/cashouts", actions = listOf(
            Action("Release Payout", "admin/cashout_release", confirm = true, showWhen = listOf("PENDING")),
            Action("Reject Cash Out", form = "reject", showWhen = listOf("PENDING"))
        ), filterKey = "status", filterChoices = listOf("PENDING", "RELEASED", "REJECTED")),
        "discount_records" to Screen("Discount records", "admin/discount_records", "discount_record", "Record a discount"),
        "discounts" to Screen("Discounts", "admin/discounts", "discount", "Add discount", listOf(Action("Edit", form = "discount"))),
        "categories" to Screen("Categories", "admin/categories", "category", "Add category", listOf(Action("Edit", form = "category"))),
        "establishments" to Screen("Establishments", "admin/establishments", "establishment", "Add establishment",
            listOf(Action("Edit", form = "establishment"))),
        "notifications" to Screen("Announcements", "admin/notifications", "announce", "New announcement"),
        "admins" to Screen("Administrators", "admin/admins", "admin_add", "Add administrator",
            listOf(Action("Activate / deactivate", "admin/admin_toggle"))),
        "logs" to Screen("Activity logs", "admin/logs"),
        "my_status" to Screen("Beneficiary status", "me/applications",
            actions = listOf(Action("Cancel application", "me/application_cancel", confirm = true, showWhen = listOf("PENDING")))),
        "my_programs" to Screen("Financial assistance", "me/programs",
            actions = listOf(Action("Apply for this program", form = "apply_form"))),
        "my_history" to Screen("Assistance history", "me/history"),
        "my_discounts" to Screen("Discounts and benefits", "me/discounts"),
        "my_discount_history" to Screen("My discount history", "me/discount_history"),
        "my_notifications" to Screen("Announcements", "me/notifications")
    )
}
