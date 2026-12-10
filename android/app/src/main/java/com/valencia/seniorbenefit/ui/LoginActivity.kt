package com.valencia.seniorbenefit.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModelProvider
import com.valencia.seniorbenefit.R
import com.valencia.seniorbenefit.data.Session
import com.valencia.seniorbenefit.data.json
import com.valencia.seniorbenefit.data.str

class LoginActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Session.token != null) { openMain(); return }
        setContentView(R.layout.activity_login)
        val vm = ViewModelProvider(this).get(ApiViewModel::class.java)
        val username = findViewById<EditText>(R.id.username)
        val password = findViewById<EditText>(R.id.password)
        val login = findViewById<Button>(R.id.login)

        login.setOnClickListener {
            if (username.text.isBlank() || password.text.isEmpty()) alert("Enter your username and password.")
            else vm.send("login", json("username" to username.text.trim(), "password" to password.text))
        }
        mapOf(R.id.register to "register", R.id.forgot to "forgot", R.id.reset to "reset").forEach { (id, form) ->
            findViewById<View>(id).setOnClickListener { startActivity(FormActivity.intent(this, form)) }
        }
        vm.busy.observe(this, Observer {
            findViewById<ProgressBar>(R.id.progress).visibility = if (it) View.VISIBLE else View.GONE
            login.isEnabled = !it
        })
        vm.sent.observe(this, Observer { event ->
            val success = event.take()?.let { handle(it) } ?: return@Observer
            val data = success.data?.asJsonObject ?: return@Observer
            Session.save(data.str("token"), data.str("role"), data.str("name"))
            openMain()
        })
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
