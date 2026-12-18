package com.vitamahjong.bot

import android.app.Application
import android.util.Log
import com.vitamahjong.bot.data.SettingsRepository
import org.opencv.android.OpenCVLoader

class VitaBotApp : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set

    var isOpenCvLoaded: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        settingsRepository = SettingsRepository(this)
        isOpenCvLoaded = OpenCVLoader.initLocal()
        if (!isOpenCvLoaded) {
            Log.e("VitaBotApp", "Failed to initialize OpenCV locally")
        } else {
            Log.i("VitaBotApp", "OpenCV initialized successfully")
        }
    }

    companion object {
        lateinit var instance: VitaBotApp
            private set
    }
}
