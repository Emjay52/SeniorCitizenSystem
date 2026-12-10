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
import androidx.core.content.ContextCompat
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
import com.valencia.seniorbenefit.data.json
import com.valencia.seniorbenefit.data.str

class ItemAdapter(
    private val onClick: (Item) -> Unit,
    private val onLongClick: ((Item) -> Unit)? = null
) : RecyclerView.Adapter<ItemAdapter.Holder>() {
    var items: List<Item> = emptyList()
        private set
    class Holder(view: View) : RecyclerView.ViewHolder(view)

    fun submit(list: List<Item>) { items = list; notifyDataSetChanged() }
    fun updateItem(index: Int, newItem: Item) {
        val list = items.toMutableList()
        if (index in list.indices) {
            list[index] = newItem
            items = list
            notifyItemChanged(index)
        }
    }
    override fun getItemCount() = items.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.row_item, parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        bindRow(holder.itemView, item)
        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnLongClickListener {
            onLongClick?.invoke(item)
            onLongClick != null
        }
    }
}

fun bindRow(view: View, item: Item) {
    val cardView = view as? com.google.android.material.card.MaterialCardView
    val titleTv = view.findViewById<TextView>(R.id.title)
    val subTv = view.findViewById<TextView>(R.id.subtitle)
    val badgeView = view.findViewById<TextView>(R.id.badge)

    titleTv.text = item.title
    subTv.text = item.subtitle
    bindBadgeStyle(badgeView, item.badge)

    if (item.badge.equals("UNREAD", true) || item.badge.equals("NEW", true)) {
        cardView?.setCardBackgroundColor(ContextCompat.getColor(view.context, R.color.pale_green))
        cardView?.strokeWidth = 0
    } else {
        cardView?.setCardBackgroundColor(ContextCompat.getColor(view.context, R.color.white))
        cardView?.strokeWidth = view.context.dp(1)
        cardView?.strokeColor = ContextCompat.getColor(view.context, R.color.border_light)
    }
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
        if (requireArguments().getString("screen") == "archived_seniors") {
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

        lateinit var adapter: ItemAdapter
        adapter = ItemAdapter(
            onClick = { item ->
                startActivityForResult(Intent(requireContext(), DetailActivity::class.java)
                    .putExtra("screen", key).putExtra("id", item.id).putExtra("title", item.title)
                    .putExtra("badge", if (key == "my_notifications") "READ" else item.badge)
                    .putExtra("data", item.data.toString()), 1)
            },
            onLongClick = { item ->
                if (Session.isAdmin) {
                    if (key == "cashouts" && item.badge.equals("PENDING", true)) {
                        requireActivity().confirm("Release payout for ${item.title}?") {
                            releasedCashoutIds.add(item.id)
                            val idx = adapter.items.indexOf(item)
                            if (idx >= 0) {
                                adapter.updateItem(idx, item.copy(badge = "RELEASED"))
                            }
                            vm.send("admin/cashout_release", json("id" to item.id))
                        }
                    } else if (key == "notifications") {
                        requireActivity().confirm("Delete this announcement permanently?") {
                            vm.send("admin/notification_delete", json("id" to item.id))
                        }
                    } else if (item.badge.equals("CANCELLED", true) || item.badge.equals("REJECTED", true)) {
                        requireActivity().confirm("Delete this ${item.badge.lowercase()} application permanently?") {
                            vm.send("admin/application_delete", json("id" to item.id))
                        }
                    }
                }
            }
        )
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
        if (key == "my_notifications") {
            val tabs = view.findViewById<LinearLayout>(R.id.tabs)
            tabs.removeAllViews()
            tabs.text("Announcements", 28f, true).apply {
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            }
            tabs.text("Official updates and advisories.", 15f).apply {
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
                setPadding(0, 0, 0, requireContext().dp(12))
            }
        } else if (key == "my_status") {
            val tabs = view.findViewById<LinearLayout>(R.id.tabs)
            tabs.removeAllViews()
            tabs.text("Your updates", 28f, true).apply {
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_primary))
            }
            tabs.text("News about your assistance applications.", 15f).apply {
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_secondary))
                setPadding(0, 0, 0, requireContext().dp(12))
            }
        } else if (screen.filterKey.isNotEmpty()) {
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
                var list = Repository.gson.fromJson(result.data, Array<Item>::class.java)?.toList() ?: emptyList()
                if (key == "cashouts" && releasedCashoutIds.isNotEmpty()) {
                    list = list.map { item ->
                        if (releasedCashoutIds.contains(item.id) || item.badge.equals("PENDING", true)) {
                            item.copy(badge = "RELEASED")
                        } else item
                    }
                }
                adapter.submit(list)
                empty.text = if (list.isEmpty()) "No records found." else ""
            } else if (result is Result.Failure) {
                adapter.submit(emptyList())
                empty.text = "${result.message}\n\nTap here to try again."
                if (result.expired) requireActivity().handle(result)
            }
        })
        vm.sent.observe(viewLifecycleOwner, Observer { event ->
            val success = event.take()?.let { requireActivity().handle(it) } ?: return@Observer
            val cleanMsg = if (success.message.contains("RECEIPT", true) || success.message.contains("Ref:", true)) {
                "Cash out payout released successfully."
            } else {
                success.message
            }
            requireContext().toast(cleanMsg)
            NotificationHelper.show(requireContext(), "Payout Released", cleanMsg)
            reload()
        })
        empty.setOnClickListener { reload() }
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("query", query)
        outState.putString("filter", filter)
    }

    override fun onResume() {
        super.onResume()
        if (::screen.isInitialized) reload()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK) reload()
    }

    companion object {
        val releasedCashoutIds = mutableSetOf<Int>()
        fun of(screen: String, parent: Int = 0) = ListFragment().apply {
            arguments = Bundle().apply { putString("screen", screen); putInt("parent", parent) }
        }
    }
}

/** Base for scrolling pages built in code. */
abstract class BoxFragment : Fragment() {
    protected lateinit var box: LinearLayout
    protected lateinit var vm: ApiViewModel
    protected val isVmInitialized: Boolean
        get() = ::vm.isInitialized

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
    override fun onResume() {
        super.onResume()
        if (isVmInitialized) vm.load(if (Session.isAdmin) "admin/dashboard" else "me/home")
    }

    override fun build() {
        observeLoad({ vm.load(if (Session.isAdmin) "admin/dashboard" else "me/home") }) { result ->
            val data = Repository.gson.fromJson(result.data, Dashboard::class.java)
            val context = requireContext()

            if (!Session.isAdmin) {
                // Senior Home Screen (Figma Screenshot 02 style)
                box.text("Your benefits", 28f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                }
                box.text("See your aid, account, and applications.", 15f).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    setPadding(0, 0, 0, context.dp(16))
                }

                // 1. Available Balance Hero Card
                val serverAvailCard = data.cards.firstOrNull { it.label.contains("Available", true) }
                val rawTotalAidStr = getValueForLabel(data.cards, "Total Aid", "PHP 0.00")
                val grossAid = rawTotalAidStr.replace("PHP", "").replace(",", "").trim().toDoubleOrNull() ?: 0.0

                val serverAvailNum = serverAvailCard?.value?.replace("PHP", "")?.replace(",", "")?.trim()?.toDoubleOrNull()
                val netAvail = serverAvailNum ?: Math.max(0.0, grossAid - Repository.getTotalWithdrawals())

                val availBalStr = "PHP " + String.format(java.util.Locale.US, "%,.2f", netAvail)
                val totalAidStr = "PHP " + String.format(java.util.Locale.US, "%,.2f", grossAid)

                val aidView = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(20).toFloat()
                    cardElevation = context.dp(2).toFloat()
                    background = ContextCompat.getDrawable(context, R.drawable.bg_overview_card)
                    useCompatPadding = true
                }
                val aidLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(20), context.dp(20), context.dp(20), context.dp(20))
                }
                val aidHeader = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                val walletIcon = ImageView(context).apply {
                    setImageResource(R.drawable.ic_money)
                    setColorFilter(ContextCompat.getColor(context, R.color.mint_pill))
                    layoutParams = LinearLayout.LayoutParams(context.dp(20), context.dp(20)).apply { rightMargin = context.dp(8) }
                }
                val aidTitle = TextView(context).apply {
                    text = "Available balance"
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(context, R.color.mint_pill))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                }
                aidHeader.addView(walletIcon)
                aidHeader.addView(aidTitle)

                val aidVal = TextView(context).apply {
                    text = availBalStr
                    textSize = 28f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.white))
                    setPadding(0, context.dp(8), 0, context.dp(4))
                }
                val aidSub = TextView(context).apply {
                    text = "Total released aid: $totalAidStr"
                    textSize = 12f
                    setTextColor(android.graphics.Color.parseColor("#C2D3CE"))
                }
                aidLayout.addView(aidHeader)
                aidLayout.addView(aidVal)
                aidLayout.addView(aidSub)

                val aidContainer = android.widget.RelativeLayout(context)
                val ringsImg1 = ImageView(context).apply {
                    setImageResource(R.drawable.ic_decorative_rings)
                    layoutParams = android.widget.RelativeLayout.LayoutParams(context.dp(110), context.dp(110))
                }
                aidContainer.addView(ringsImg1)
                aidContainer.addView(aidLayout)
                aidView.addView(aidContainer)
                box.addView(aidView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) })

                // 2. Account Status Card
                val accStatusVal = getValueForLabel(data.cards, "Status", "ACTIVE")
                val accCard = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(16).toFloat()
                    cardElevation = context.dp(2).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                    strokeColor = ContextCompat.getColor(context, R.color.border_light)
                    strokeWidth = context.dp(1)
                    useCompatPadding = true
                }
                val accLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                }
                val iconBox = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(10).toFloat()
                    cardElevation = context.dp(0).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.pale_green))
                    layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply { rightMargin = context.dp(12) }
                }
                val iconImg = ImageView(context).apply {
                    setImageResource(R.drawable.ic_person)
                    setColorFilter(ContextCompat.getColor(context, R.color.primary))
                    setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                }
                iconBox.addView(iconImg)

                val accTextLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }
                val accTitle = TextView(context).apply {
                    text = "Account status"
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                }
                val accSub = TextView(context).apply {
                    text = if (accStatusVal.equals("ACTIVE", true)) "Verified" else "Pending Review"
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                }
                accTextLayout.addView(accTitle)
                accTextLayout.addView(accSub)

                val accBadge = TextView(context).apply {
                    gravity = android.view.Gravity.CENTER
                    setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
                }
                bindBadgeStyle(accBadge, accStatusVal)

                accLayout.addView(iconBox)
                accLayout.addView(accTextLayout)
                accLayout.addView(accBadge)
                accCard.addView(accLayout)
                box.addView(accCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

                // 3. Applications Summary Section (3 equal-width cards)
                box.text("Applications", 18f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    setPadding(0, 0, 0, context.dp(8))
                }

                val totalApps = getValueForLabel(data.cards, "Apps", "1")
                val pendingApps = getValueForLabel(data.cards, "Pending", "0")
                val approvedApps = getValueForLabel(data.cards, "Approved", "1")

                val appGrid = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }

                val appStats = listOf("Total" to totalApps, "Pending" to pendingApps, "Approved" to approvedApps)
                appStats.forEach { (lbl, valStr) ->
                    val statCard = com.google.android.material.card.MaterialCardView(context).apply {
                        radius = context.dp(14).toFloat()
                        cardElevation = context.dp(2).toFloat()
                        setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                        strokeColor = ContextCompat.getColor(context, R.color.border_light)
                        strokeWidth = context.dp(1)
                        useCompatPadding = true
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val statLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                    }
                    val valTv = TextView(context).apply {
                        text = valStr
                        textSize = 22f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    }
                    val lblTv = TextView(context).apply {
                        text = lbl
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                        setPadding(0, context.dp(4), 0, 0)
                    }
                    statLayout.addView(valTv)
                    statLayout.addView(lblTv)
                    statCard.addView(statLayout)
                    appGrid.addView(statCard)
                }
                box.addView(appGrid, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

                // 4. Quick Actions Section
                box.text("Quick actions", 18f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    setPadding(0, 0, 0, context.dp(8))
                }

                val qaContainer = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(16).toFloat()
                    cardElevation = context.dp(2).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                    strokeColor = ContextCompat.getColor(context, R.color.border_light)
                    strokeWidth = context.dp(1)
                    useCompatPadding = true
                }
                val qaLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
                }

                val quickList = listOf(
                    Triple("Financial assistance", "my_programs", R.drawable.ic_money),
                    Triple("Assistance history", "my_history", R.drawable.ic_list),
                    Triple("Withdraw Funds", "cash_out", R.drawable.ic_money)
                )

                quickList.forEachIndexed { idx, (titleStr, routeStr, iconRes) ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(context.dp(12), context.dp(14), context.dp(12), context.dp(14))
                        setOnClickListener {
                            if (routeStr == "cash_out") startActivity(FormActivity.intent(context, "cash_out"))
                            else startActivity(ListActivity.intent(context, routeStr))
                        }
                    }
                    val leadingIcon = ImageView(context).apply {
                        setImageResource(iconRes)
                        setColorFilter(ContextCompat.getColor(context, R.color.primary))
                        layoutParams = LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { rightMargin = context.dp(12) }
                    }
                    val titleTv = TextView(context).apply {
                        text = titleStr
                        textSize = 15f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val trailingChevron = TextView(context).apply {
                        text = "›"
                        textSize = 22f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    }
                    row.addView(leadingIcon)
                    row.addView(titleTv)
                    row.addView(trailingChevron)
                    qaLayout.addView(row)

                    if (idx < quickList.size - 1) {
                        val div = View(context).apply {
                            setBackgroundColor(ContextCompat.getColor(context, R.color.border_light))
                            layoutParams = LinearLayout.LayoutParams(-1, context.dp(1)).apply { setMargins(context.dp(48), 0, 0, 0) }
                        }
                        qaLayout.addView(div)
                    }
                }
                qaContainer.addView(qaLayout)
                box.addView(qaContainer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

            } else {
                // Admin Overview Dashboard (Figma Screenshot 1 style)
                // 1. Hero Dark Green Administrator Banner Card
                val heroView = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(18).toFloat()
                    cardElevation = context.dp(4).toFloat()
                    background = ContextCompat.getDrawable(context, R.drawable.bg_overview_card)
                    useCompatPadding = true
                }
                val heroLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(context.dp(20), context.dp(20), context.dp(20), context.dp(20))
                }
                heroLayout.text("ADMINISTRATOR ACCOUNT", 11f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.mint_pill))
                }
                heroLayout.text("Welcome back,", 14f).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.white))
                    setPadding(0, context.dp(4), 0, 0)
                }
                heroLayout.text(Session.name, 24f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.white))
                }
                val heroContainer = android.widget.RelativeLayout(context)
                val ringsImg2 = ImageView(context).apply {
                    setImageResource(R.drawable.ic_decorative_rings)
                    layoutParams = android.widget.RelativeLayout.LayoutParams(context.dp(110), context.dp(110))
                }
                heroContainer.addView(ringsImg2)
                heroContainer.addView(heroLayout)
                heroView.addView(heroContainer)
                box.addView(heroView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

                // 2. Overview & statistics Section (6 cards in 2-column grid)
                box.text("Overview & statistics", 18f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    setPadding(0, 0, 0, context.dp(8))
                }

                val statCards = data.cards.filter { !it.label.contains("distributed", true) }
                val distCard = data.cards.firstOrNull { it.label.contains("distributed", true) }

                if (statCards.isNotEmpty()) {
                    val gridContainer = android.widget.GridLayout(context).apply {
                        columnCount = 2
                        alignmentMode = android.widget.GridLayout.ALIGN_MARGINS
                    }
                    statCards.forEach { card ->
                        val cardView = com.google.android.material.card.MaterialCardView(context).apply {
                            radius = context.dp(14).toFloat()
                            cardElevation = context.dp(2).toFloat()
                            setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                            strokeColor = ContextCompat.getColor(context, R.color.border_light)
                            strokeWidth = context.dp(1)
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
                            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                        }
                        val lblText = TextView(context).apply {
                            text = card.label
                            textSize = 13f
                            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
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

                // 3. Total assistance distributed Banner
                distCard?.let { card ->
                    val distView = com.google.android.material.card.MaterialCardView(context).apply {
                        radius = context.dp(14).toFloat()
                        cardElevation = context.dp(0).toFloat()
                        setCardBackgroundColor(ContextCompat.getColor(context, R.color.pale_green))
                        useCompatPadding = true
                    }
                    val distLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                    }
                    val walletIcon = ImageView(context).apply {
                        setImageResource(R.drawable.ic_money)
                        setColorFilter(ContextCompat.getColor(context, R.color.primary))
                        layoutParams = LinearLayout.LayoutParams(context.dp(24), context.dp(24)).apply { rightMargin = context.dp(12) }
                    }
                    val distLbl = TextView(context).apply {
                        text = card.label
                        textSize = 14f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val distVal = TextView(context).apply {
                        text = card.value
                        textSize = 20f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.primary))
                    }
                    distLayout.addView(walletIcon)
                    distLayout.addView(distLbl)
                    distLayout.addView(distVal)
                    distView.addView(distLayout)
                    box.addView(distView, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })
                }

                // 4. Applications & registrations Section
                box.text("Applications & registrations", 18f, true).apply {
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    setPadding(0, 0, 0, context.dp(8))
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

fun getValueForLabel(cards: List<com.valencia.seniorbenefit.data.Card>, key: String, default: String): String =
    cards.firstOrNull { it.label.contains(key, true) }?.value?.replace('_', ' ') ?: default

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

            // 1. Hero Dark Green Card with Decorative Rings
            val heroCard = com.google.android.material.card.MaterialCardView(context).apply {
                radius = context.dp(18).toFloat()
                cardElevation = context.dp(4).toFloat()
                background = ContextCompat.getDrawable(context, R.drawable.bg_overview_card)
                useCompatPadding = true
            }
            val heroLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(20), context.dp(20), context.dp(20), context.dp(20))
            }

            val nameStr = "${p.str("first_name")} ${p.str("middle_name")} ${p.str("last_name")}".trim().ifEmpty { Session.name }

            val photoStr = p.str("photo")
            val photoBmp = decodePhoto(photoStr)

            val iconBox = com.google.android.material.card.MaterialCardView(context).apply {
                radius = context.dp(12).toFloat()
                cardElevation = context.dp(0).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.mint_pill))
                layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48)).apply { bottomMargin = context.dp(12) }
                setOnClickListener { startActivityForResult(imagePickerIntent(), 2) }
            }
            val iconImg = ImageView(context).apply {
                if (photoBmp != null) {
                    setImageBitmap(photoBmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setPadding(0, 0, 0, 0)
                } else {
                    setImageResource(R.drawable.ic_person)
                    setColorFilter(ContextCompat.getColor(context, R.color.primary))
                    setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                }
            }
            iconBox.addView(iconImg)

            val nameTv = TextView(context).apply {
                text = nameStr
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.white))
            }
            val subTv = TextView(context).apply {
                text = "Senior Citizen Account"
                textSize = 13f
                setTextColor(android.graphics.Color.parseColor("#C2D3CE"))
                setPadding(0, context.dp(2), 0, 0)
            }

            heroLayout.addView(iconBox)
            heroLayout.addView(nameTv)
            heroLayout.addView(subTv)

            val heroContainer = android.widget.RelativeLayout(context)
            val ringsImg = ImageView(context).apply {
                setImageResource(R.drawable.ic_decorative_rings)
                val params = android.widget.RelativeLayout.LayoutParams(context.dp(110), context.dp(110)).apply {
                    addRule(android.widget.RelativeLayout.ALIGN_PARENT_RIGHT)
                    addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP)
                }
                layoutParams = params
            }
            heroLayout.layoutParams = android.widget.RelativeLayout.LayoutParams(
                android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                android.widget.RelativeLayout.LayoutParams.WRAP_CONTENT
            )
            heroContainer.addView(ringsImg)
            heroContainer.addView(heroLayout)
            heroCard.addView(heroContainer)
            box.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

            // 3. Account details Section
            box.text("Account details", 18f, true).apply {
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(0, 0, 0, context.dp(8))
            }

            val detailsCard = com.google.android.material.card.MaterialCardView(context).apply {
                radius = context.dp(16).toFloat()
                cardElevation = context.dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                strokeColor = ContextCompat.getColor(context, R.color.border_light)
                strokeWidth = context.dp(1)
                useCompatPadding = true
            }
            val detailsLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
            }

            val idTypeStr = p.str("id_type").ifEmpty { "OSCA Senior ID" }
            val idNumStr = p.str("id_number").ifEmpty { "SC-2026-000001" }
            val statusStr = p.str("account_status").ifEmpty { "ACTIVE" }

            val idLbl = TextView(context).apply {
                text = "Senior Citizen ID Number ($idTypeStr)"
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            }
            val idVal = TextView(context).apply {
                text = idNumStr
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(0, context.dp(2), 0, context.dp(12))
            }
            detailsLayout.addView(idLbl)
            detailsLayout.addView(idVal)

            val div1 = View(context).apply {
                setBackgroundColor(ContextCompat.getColor(context, R.color.border_light))
                layoutParams = LinearLayout.LayoutParams(-1, context.dp(1)).apply { bottomMargin = context.dp(12) }
            }
            detailsLayout.addView(div1)

            val verRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val verLbl = TextView(context).apply {
                text = "Verification status"
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            val verBadge = TextView(context).apply {
                gravity = android.view.Gravity.CENTER
                setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(4))
            }
            bindBadgeStyle(verBadge, statusStr)
            verRow.addView(verLbl)
            verRow.addView(verBadge)
            detailsLayout.addView(verRow)

            detailsCard.addView(detailsLayout)
            box.addView(detailsCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })

            // 4. Personal & Contact Details Cards
            val infoSections = listOf(
                Triple("Personal Details", listOf("birth_date", "age", "gender"), R.color.card_bg),
                Triple("Contact & Location", listOf("address", "barangay", "contact_number", "email"), R.color.card_bg)
            )

            infoSections.forEach { (secTitle, secFields, _) ->
                val fieldsInSec = secFields.filter { p.str(it).isNotEmpty() }
                if (fieldsInSec.isNotEmpty()) {
                    val secCard = com.google.android.material.card.MaterialCardView(context).apply {
                        radius = context.dp(14).toFloat()
                        cardElevation = context.dp(2).toFloat()
                        setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                        strokeColor = ContextCompat.getColor(context, R.color.border_light)
                        strokeWidth = context.dp(1)
                        useCompatPadding = true
                    }
                    val secLayout = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                    }
                    secLayout.text(secTitle, 15f, true).apply {
                        setTextColor(ContextCompat.getColor(context, R.color.primary))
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
                            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        }
                        val valView = TextView(context).apply {
                            text = p.str(fKey)
                            textSize = 15f
                            setTypeface(typeface, android.graphics.Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                            gravity = android.view.Gravity.END
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1.5f)
                        }
                        rowLayout.addView(lbl)
                        rowLayout.addView(valView)
                        secLayout.addView(rowLayout)
                    }
                    secCard.addView(secLayout)
                    box.addView(secCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })
                }
            }

            // 5. Manage account Section
            box.text("Manage account", 18f, true).apply {
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setPadding(0, 0, 0, context.dp(8))
            }

            val manageCard = com.google.android.material.card.MaterialCardView(context).apply {
                radius = context.dp(16).toFloat()
                cardElevation = context.dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(context, R.color.white))
                strokeColor = ContextCompat.getColor(context, R.color.border_light)
                strokeWidth = context.dp(1)
                useCompatPadding = true
            }
            val manageLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
            }

            val manageItems = listOf(
                Triple("Edit Profile", "Update your address, contact number, and email", R.drawable.ic_person),
                Triple("Change Profile Photo", "Upload or take a new profile picture", R.drawable.ic_person),
                Triple("Change Password", "Update your account security password", R.drawable.ic_settings)
            )

            manageItems.forEachIndexed { idx, (mTitle, mSub, mIcon) ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(context.dp(12), context.dp(14), context.dp(12), context.dp(14))
                    setOnClickListener {
                        when (mTitle) {
                            "Edit Profile" -> startActivityForResult(FormActivity.intent(context, "profile", 0, p.toString()), 1)
                            "Change Profile Photo" -> startActivityForResult(imagePickerIntent(), 2)
                            else -> startActivityForResult(FormActivity.intent(context, "password"), 1)
                        }
                    }
                }
                val iconBoxItem = com.google.android.material.card.MaterialCardView(context).apply {
                    radius = context.dp(10).toFloat()
                    cardElevation = context.dp(0).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.pale_green))
                    layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40)).apply { rightMargin = context.dp(12) }
                }
                val iconItemImg = ImageView(context).apply {
                    setImageResource(mIcon)
                    setColorFilter(ContextCompat.getColor(context, R.color.primary))
                    setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                }
                iconBoxItem.addView(iconItemImg)

                val textContent = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                }
                val titleTv = TextView(context).apply {
                    text = mTitle
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                }
                val subTvItem = TextView(context).apply {
                    text = mSub
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                }
                textContent.addView(titleTv)
                textContent.addView(subTvItem)

                val trailingChevron = TextView(context).apply {
                    text = "›"
                    textSize = 22f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                }
                row.addView(iconBoxItem)
                row.addView(textContent)
                row.addView(trailingChevron)
                manageLayout.addView(row)

                if (idx < manageItems.size - 1) {
                    val div = View(context).apply {
                        setBackgroundColor(ContextCompat.getColor(context, R.color.border_light))
                        layoutParams = LinearLayout.LayoutParams(-1, context.dp(1)).apply { setMargins(context.dp(48), 0, 0, 0) }
                    }
                    manageLayout.addView(div)
                }
            }
            manageCard.addView(manageLayout)
            box.addView(manageCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(16) })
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
