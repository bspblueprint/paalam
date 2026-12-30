package com.bspblueprint.paalam

import android.app.Application

class PaalamApp : Application() {
    lateinit var model: AppModel
        private set

    override fun onCreate() {
        super.onCreate()
        model = AppModel(this)
    }
}
