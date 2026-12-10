package com.valencia.seniorbenefit.ui

import android.os.Bundle
import android.view.MenuItem
import android.widget.ImageView
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.navigation.NavigationView
import com.google.gson.JsonObject
import com.valencia.seniorbenefit.R
import com.valencia.seniorbenefit.data.Result
import com.valencia.seniorbenefit.data.Session
import com.valencia.seniorbenefit.data.str

class MainActivity : AppCompatActivity() {
    private lateinit var drawer: DrawerLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Session.token == null) { goToLogin(); return }
        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawer)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        val toggle = ActionBarDrawerToggle(this, drawer, toolbar, R.string.app_name, R.string.app_name)
        drawer.addDrawerListener(toggle)
        toggle.syncState()

        val vm = ViewModelProvider(this).get(ApiViewModel::class.java)
        vm.sent.observe(this, Observer { if (it.take() != null) goToLogin() })

        val nav = findViewById<NavigationView>(R.id.nav)
        nav.getHeaderView(0)?.let { header ->
            header.findViewById<android.widget.TextView>(R.id.nav_header_title)?.text = Session.name
            header.findViewById<android.widget.TextView>(R.id.nav_header_subtitle)?.text = if (Session.isAdmin) "Administrator Account" else "Senior Citizen Account"
            if (!Session.isAdmin) {
                val headerIcon = header.findViewById<ImageView>(R.id.nav_header_icon)
                if (headerIcon != null) {
                    val profileVm = ViewModelProvider(this).get(ApiViewModel::class.java)
                    profileVm.loaded.observe(this, Observer { result ->
                        if (result is Result.Success) {
                            try {
                                val base64 = result.data?.asJsonObject?.str("photo") ?: ""
                                decodePhoto(base64)?.let { headerIcon.setImageBitmap(it) }
                            } catch (e: Exception) {}
                        }
                    })
                    profileVm.load("me/profile")
                }
            }
        }
        nav.inflateMenu(if (Session.isAdmin) R.menu.admin else R.menu.senior)
        nav.setNavigationItemSelectedListener { item ->
            drawer.closeDrawer(GravityCompat.START)
            if (item.itemId == R.id.nav_logout) {
                confirm("Log out of ${Session.name}?") { vm.send("logout") }
                false
            } else if (item.itemId == R.id.nav_cash_out) {
                startActivity(FormActivity.intent(this, "cash_out"))
                true
            } else { show(item); true }
        }
        val first = nav.menu.getItem(0)
        if (savedInstanceState == null) show(first) else title = savedInstanceState.getString("title")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("title", title?.toString())
    }

    private fun show(item: MenuItem) {
        val fragment: Fragment = when (item.itemId) {
            R.id.nav_dashboard, R.id.nav_home -> DashboardFragment()
            R.id.nav_seniors -> ListFragment.of("seniors")
            R.id.nav_archived_seniors -> ListFragment.of("archived_seniors")
            R.id.nav_applications -> ListFragment.of("applications")
            R.id.nav_programs -> ListFragment.of("programs")
            R.id.nav_transactions -> ListFragment.of("transactions")
            R.id.nav_discounts -> MenuFragment.of("discounts")
            R.id.nav_notifications -> ListFragment.of("notifications")
            R.id.nav_reports -> ReportsFragment()
            R.id.nav_admins -> MenuFragment.of("users")
            R.id.nav_settings -> MenuFragment.of("settings")
            R.id.nav_profile -> ProfileFragment()
            R.id.nav_status -> ListFragment.of("my_status")
            R.id.nav_assistance -> ListFragment.of("my_programs")
            R.id.nav_history -> ListFragment.of("my_history")
            R.id.nav_discounts_me -> MenuFragment.of("my_discounts")
            else -> ListFragment.of("my_notifications")
        }
        item.isChecked = true
        title = item.title
        supportFragmentManager.beginTransaction().replace(R.id.content, fragment).commit()
    }

    override fun onBackPressed() {
        if (drawer.isDrawerOpen(GravityCompat.START)) drawer.closeDrawer(GravityCompat.START) else super.onBackPressed()
    }
}
