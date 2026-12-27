package com.example.hokkeynapominanie

import android.app.Application
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Palette.applyTheme(this)
        KhlApi.cacheDir = File(filesDir, "api_cache").apply { mkdirs() }
        RemoteImages.cacheDir = File(filesDir, "image_cache").apply { mkdirs() }
    }
}
