package com.multispace.shell

import android.app.Application
import android.content.Context
import com.multispace.engine.VirtualCore

class ShellApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        VirtualCore.initInAttachBaseContext(this)
    }

    override fun onCreate() {
        super.onCreate()
        VirtualCore.get()?.onApplicationCreate()
    }
}
