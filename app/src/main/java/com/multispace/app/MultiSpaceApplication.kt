package com.multispace.app

import android.app.Application
import android.os.Build
import android.webkit.WebView
import com.multispace.app.data.MultiSpaceDatabase
import com.multispace.app.data.MultiSpaceRepository

class MultiSpaceApplication : Application() {
    lateinit var database: MultiSpaceDatabase
        private set
    lateinit var repository: MultiSpaceRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        val procName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) getProcessName() else packageName
        if (procName.endsWith(":browser")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { WebView.setDataDirectorySuffix("privacy_browser") }
            }
            return
        }
        database = MultiSpaceDatabase.create(this)
        repository = MultiSpaceRepository(this, database)
    }

    companion object {
        lateinit var instance: MultiSpaceApplication
            private set
    }
}
