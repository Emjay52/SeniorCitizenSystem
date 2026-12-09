package com.valencia.seniorbenefit.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import com.valencia.seniorbenefit.R
import com.valencia.seniorbenefit.data.Dashboard
import com.valencia.seniorbenefit.data.Item
import com.valencia.seniorbenefit.data.Option
import com.valencia.seniorbenefit.data.Repository
import com.valencia.seniorbenefit.data.Result
import com.valencia.seniorbenefit.data.Session

class ItemAdapter(private val onClick: (Item) -> Unit) : RecyclerView.Adapter<ItemAdapter.Holder>() {
    private var items: List<Item> = emptyList()
    class Holder(view: View) : RecyclerView.ViewHolder(view)

    fun submit(list: List<Item>) { items = list; notifyDataSetChanged() }
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.row_item, parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        bindRow(holder.itemView, item)
        holder.itemView.setOnClickListener { onClick(item) }
    }
}

fun bindRow(view: View, item: Item) {
    view.findViewById<TextView>(R.id.title).text = item.title
    view.findViewById<TextView>(R.id.subtitle).text = item.subtitle
    val badgeView = view.findViewById<TextView>(R.id.badge)
    bindBadgeStyle(badgeView, item.badge)
}

/** Searchable list with loading, empty and error states. */
class ListFragment : Fragment() {
    private lateinit var vm: ApiViewModel
    private lateinit var options: ApiViewModel
    private lateinit var screen: Screen
    private var query = ""
    private var filter = ""

    private fun reload() {
        val body = json("search" to query, "id" to requireArguments().getInt("parent"))
        if (screen.filterKey.isNotEmpty()) body.addProperty(screen.filterKey, filter)
        val screenName = requireArguments().getString("screen") ?: ""
        if (screenName == "archived_seniors" || screenName == "archived_applications") {
            body.addProperty("archived", "1")
        }
        vm.load(screen.route, body)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_list, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val key = requireArguments().getString("screen") ?: ""
        screen = Screens.all.getValue(key)
        vm = ViewModelProvider(this).get(ApiViewModel::class.java)
        options = ViewModelProvider(this).get("options", ApiViewModel::class.java)
        query = savedInstanceState?.getString("query") ?: query
        filter = savedInstanceState?.getString("filter") ?: filter

        val adapter = ItemAdapter { item ->
            startActivityForResult(Intent(requireContext(), DetailActivity::class.java)
                .putExtra("screen", key).putExtra("id", item.id).putExtra("title", item.title)
                .putExtra("badge", item.badge).putExtra("data", item.data.toString()), 1)
        }
        view.findViewById<RecyclerView>(R.id.list).adapter = adapter
        val empty = view.findViewById<TextView>(R.id.empty)
        val search = view.findViewById<SearchView>(R.id.search)
        search.setQuery(query, false)
        search.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(text: String?): Boolean { query = text ?: ""; reload(); search.clearFocus(); return true }
            override fun onQueryTextChange(text: String?): Boolean {
                if (text.isNullOrEmpty() && query.isNotEmpty()) { query = ""; reload() }
                return true
            }
        })
        view.findViewById<Button>(R.id.add).apply {
            val form = screen.add ?: return@apply
            visibility = View.VISIBLE
            text = screen.addLabel
            setOnClickListener { startActivityForResult(FormActivity.intent(requireContext(), form), 1) }
        }
        if (screen.filterKey.isNotEmpty()) {
            val tabs = view.findViewById<LinearLayout>(R.id.tabs)
            val label = { "Filter by ${screen.filterKey}: ${if (filter.isEmpty()) "All" else filter.replace('_', ' ')}" }
            val choose = { list: List<Option>, button: Button ->
                pickOption(requireContext(), pretty(screen.filterKey), listOf(Option("", "All")) + list) {
                    filter = it.value; button.text = label(); reload()
                }
            }
            var filterButton: Button? = null
            filterButton = tabs.button(label()) {
                if (screen.filterSource.isEmpty()) choose(screen.filterChoices.map { Option(it, it) }, filterButton!!)
                else options.send("admin/options", json("type" to screen.filterSource))
            }
            options.sent.observe(viewLifecycleOwner, Observer { event ->
                val success = event.take()?.let { requireActivity().handle(it) } ?: return@Observer
                choose(parseOptions(success), filterButton!!)
            })
        }

        vm.busy.observe(viewLifecycleOwner, Observer {
            view.findViewById<ProgressBar>(R.id.progress).visibility = if (it) View.VISIBLE else View.GONE
        })
        vm.loaded.observe(viewLifecycleOwner, Observer { result ->
            if (result is Result.Success) {
                val list = Repository.gson.fromJson(result.data, Array<Item>::class.java)?.toList() ?: emptyList()
                adapter.submit(list)
                empty.text = if (list.isEmpty()) "No records found." else ""
            } else if (result is Result.Failure) {
                adapter.submit(emptyList())
                empty.text = "${result.message}\n\nTap here to try again."
                if (result.expired) requireActivity().handle(result)
            }
        })
        empty.setOnClickListener { reload() }
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", query)
        outState.putString("filter", filter)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK) reload()
    }

    companion object {
        fun of(screen: String, parent: Int = 0) = ListFragment().apply {
            arguments = Bundle().apply { putString("screen", screen); putInt("parent", parent) }
        }
    }
}

/** Base for scrolling pages built in code. */
abstract class BoxFragment : Fragment() {
    protected lateinit var box: LinearLayout
    protected lateinit var vm: ApiViewModel

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.page, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        box = view.findViewById(R.id.box)
        vm = ViewModelProvider(this).get(ApiViewModel::class.java)
        vm.busy.observe(viewLifecycleOwner, Observer {
            view.findViewById<ProgressBar>(R.id.progress).visibility = if (it) View.VISIBLE else View.GONE
        })
        build()
    }
    abstract fun build()

    /** Shows load errors with a retry button. */
    protected fun observeLoad(retry: () -> Unit, render: (Result.Success) -> Unit) {
        vm.loaded.observe(viewLifecycleOwner, Observer { result ->
            box.removeAllViews()
            if (result is Result.Success) render(result)
            else if (result is Result.Failure) {
                if (result.expired) requireActivity().handle(result)
                box.text(result.message)
                box.button("Try again") { retry() }
            }
        })
        retry()
    }
}

class DashboardFragment : BoxFragment() {
    override fun build() {
        observeLoad({ vm.load(if (Session.isAdmin) "admin/dashboard" else "me/home") }) { result ->
            val data = Repository.gson.fromJson(result.data, Dashboard::class.java)
            val context = requireContext()

            box.text("Welcome back,", 14f).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary)) }
            box.text(Session.name, 24f, true).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.primary)) }

            // 1. Modern Finora Dashboard Overview (Hero banner + 2-column cards)
            if (data.cards.isNotEmpty()) {
                box.text("Overview & Statistics", 18f, true)
                val heroCard = data.cards.firstOrNull { it.label.contains("Distributed", true) || it.label.contains("Aid", true) }
                val normalCards = data.cards.filter { it != heroCard }

                heroCard?.let { card ->
                    val heroView = com.google.android.material.card.MaterialCardView(context).apply {
                        radius = context.dp(16).toFloat()
                        cardElevation = context.dp(4).toFloat()
                        background = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.bg_overview_card)
                        useCompatPadding = true
                    }
                    val heroLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(context.dp(20), context.dp(20), context.dp(20), context.dp(20))
                    }
                    heroLayout.text(card.label, 13f).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.white)) }
                    heroLayout.text(card.value.replace('_', ' '), 28f, true).apply { setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.white)) }
                    heroView.addView(heroLayout)
                    box.addView(heroView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
                }

                if (normalCards.isNotEmpty()) {
                    val gridContainer = android.widget.GridLayout(context).apply {
                        columnCount = 2
                        alignmentMode = android.widget.GridLayout.ALIGN_MARGINS
                    }
                    normalCards.forEach { card ->
                        val cardView = com.google.android.material.card.MaterialCardView(context).apply {
                            radius = context.dp(16).toFloat()
                            cardElevation = context.dp(2).toFloat()
                            setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.white))
                            useCompatPadding = true
                        }
                        val panel = LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                        }
                        val valText = TextView(context).apply {
                            text = card.value.replace('_', ' ')
                            textSize = 22f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.primary))
                        }
                        val lblText = TextView(context).apply {
                            text = card.label
                            textSize = 13f
                            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                            setPadding(0, context.dp(4), 0, 0)
                        }
                        panel.addView(valText)
                        panel.addView(lblText)
                        cardView.addView(panel)

                        val param = android.widget.GridLayout.LayoutParams().apply {
                            width = 0
                            height = android.widget.GridLayout.LayoutParams.WRAP_CONTENT
                            columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
                            setMargins(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
                        }
                        gridContainer.addView(cardView, param)
                    }
                    box.addView(gridContainer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })
                }
            }

            // 2. Quick Actions List (Image 5 style with left vertical accent bars)
            if (data.quickActions.isNotEmpty() || !Session.isAdmin) {
                box.text("Quick Actions", 18f, true)
                val actions = data.quickActions.ifEmpty {
                    listOf(
                        com.valencia.seniorbenefit.data.QuickAction("Apply for Assistance", "Browse active government assistance programs", "my_programs", 0),
                        com.valencia.seniorbenefit.data.QuickAction("My Applications & Tracking", "View submitted applications & status timeline", "my_status", 1),
                        com.valencia.seniorbenefit.data.QuickAction("Discounts & Privileges", "Explore statutory discounts and benefits", "my_discounts", 2),
                        com.valencia.seniorbenefit.data.QuickAction("Assistance Payout History", "View past assistance releases & receipts", "my_history", 3),
                        com.valencia.seniorbenefit.data.QuickAction("Notifications & Alerts", "System announcements & updates", "my_notifications", 4)
                    )
                }
                actions.forEach { qa ->
                    bindQuickAction(box, qa) {
                        startActivity(ListActivity.intent(context, qa.route))
                    }
                }
            }

            // 3. Analytics Charts
            data.charts.forEach { chart ->
                box.text(chart.title, 18f, true)
                val max = chart.points.map { it.value }.maxOrNull() ?: 0f
                if (max <= 0f) box.text("No data yet.")
                chart.points.forEach { point ->
                    box.text("${point.label.replace('_', ' ')}: ${point.value.toInt()}", 14f)
                    val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
                    bar.max = max.toInt()
                    bar.progress = point.value.toInt()
                    box.addView(bar, LinearLayout.LayoutParams(-1, context.dp(12)))
                }
            }

            // 4. Sections & Announcements
            data.sections.forEach { section ->
                box.text(section.title, 18f, true)
                if (section.items.isEmpty()) box.text("Nothing yet.")
                section.items.forEach { item ->
                    val row = layoutInflater.inflate(R.layout.row_item, box, false)
                    bindRow(row, item)
                    box.addView(row)
                }
            }
            box.button("Refresh Dashboard") { vm.load(if (Session.isAdmin) "admin/dashboard" else "me/home") }
        }
    }
}

/** Senior's profile and ID information. */
class ProfileFragment : BoxFragment() {
    private lateinit var sender: ApiViewModel

    override fun build() {
        sender = ViewModelProvider(this).get("sender", ApiViewModel::class.java)
        sender.sent.observe(viewLifecycleOwner, Observer { event ->
            val success = event.take()?.let { requireActivity().handle(it) } ?: return@Observer
            requireContext().toast(success.message)
            vm.load("me/profile")
        })
        observeLoad({ vm.load("me/profile") }) { result ->
            val p = result.data!!.asJsonObject
            val context = requireContext()

            val photo = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(context.dp(120), context.dp(120)).apply {
                    gravity = android.view.Gravity.CENTER
                    topMargin = context.dp(8)
                    bottomMargin = context.dp(12)
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            decodePhoto(p.str("photo"))?.let { photo.setImageBitmap(it) }
            box.addView(photo)

            val nameStr = "${p.str("first_name")} ${p.str("middle_name")} ${p.str("last_name")}".trim()
            if (nameStr.isNotEmpty()) {
                box.text(nameStr, 22f, true).apply {
                    gravity = android.view.Gravity.CENTER
                    setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.primary))
                }
            }

            val status = p.str("account_status")
            if (status.isNotEmpty()) {
                val badgeView = TextView(context).apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
                }
                bindBadgeStyle(badgeView, status)
                val badgeWrapper = LinearLayout(context).apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(0, context.dp(6), 0, context.dp(12))
                    addView(badgeView)
                }
                box.addView(badgeWrapper)
            }

            val sections = listOf(
                Triple("Senior ID & Personal Details", listOf("id_number", "birth_date", "age", "gender"), R.color.card_bg),
                Triple("Contact & Location", listOf("address", "barangay", "contact_number", "email"), R.color.card_bg),
                Triple("System & Verification", listOf("registration_date", "verified_at"), R.color.card_bg)
            )

            sections.forEach { (secTitle, secFields, _) ->
                val fieldsInSec = secFields.filter { p.str(it).isNotEmpty() }
                if (fieldsInSec.isNotEmpty()) {
                    val card = com.google.android.material.card.MaterialCardView(context).apply {
                        radius = context.dp(12).toFloat()
                        cardElevation = context.dp(2).toFloat()
                        setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context, R.color.white))
                        useCompatPadding = true
                    }
                    val secLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                    }
                    secLayout.text(secTitle, 15f, true).apply {
                        setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.secondary))
                        setPadding(0, 0, 0, context.dp(8))
                    }
                    fieldsInSec.forEach { fKey ->
                        val rowLayout = LinearLayout(context).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(0, context.dp(4), 0, context.dp(4))
                        }
                        val lbl = TextView(context).apply {
                            text = pretty(fKey)
                            textSize = 13f
                            setTextColor(androidx.core.content.ContextCompat.getColor(context, R.color.text_secondary))
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        }
                        val valView = TextView(context).apply {
                            text = p.str(fKey)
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
                    card.addView(secLayout)
                    box.addView(card)
                }
            }

            box.button("Update contact details") {
                startActivityForResult(FormActivity.intent(context, "profile", 0, p.toString()), 1)
            }
            box.button("Change photo") { startActivityForResult(imagePickerIntent(), 2) }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        if (requestCode == 1) vm.load("me/profile")
        if (requestCode == 2) {
            val encoded = data?.data?.let { encodePhoto(requireContext(), it) }
            if (encoded == null) requireContext().alert("Could not read that picture.")
            else sender.send("me/photo", json("photo" to encoded))
        }
    }
}

class MenuFragment : BoxFragment() {
    override fun build() {
        val context = requireContext()
        fun open(label: String, screen: String) = box.button(label) { startActivity(ListActivity.intent(context, screen)) }
        when (requireArguments().getString("menu")) {
            "discounts" -> {
                open("Discounts", "discounts"); open("Discount categories", "categories")
                open("Participating establishments", "establishments"); open("Discount records and history", "discount_records")
            }
            "my_discounts" -> { open("Available discounts and benefits", "my_discounts"); open("My discount history", "my_discount_history") }
            "users" -> {
                open("Administrator accounts", "admins")
                box.text("Senior accounts are managed in Senior Citizen Management.")
            }
            else -> {
                box.text("Signed in as ${Session.name}", 19f, true)
                box.button("Change password") { startActivity(FormActivity.intent(context, "password")) }
                if (Session.isAdmin) open("Activity logs", "logs")
                box.text("You are logged out automatically after a period without use.")
            }
        }
    }

    companion object {
        fun of(menu: String) = MenuFragment().apply { arguments = Bundle().apply { putString("menu", menu) } }
    }
}
