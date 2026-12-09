package com.valencia.seniorbenefit

import android.app.Application
import com.valencia.seniorbenefit.data.Session

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Session.init(this)
    }
}
