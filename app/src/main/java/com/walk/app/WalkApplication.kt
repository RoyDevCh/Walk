package com.walk.app

import android.app.Application
import com.amap.api.location.AMapLocationClient

class WalkApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // 初始化高德定位
        try {
            AMapLocationClient.updatePrivacyShow(this, true, true)
            AMapLocationClient.updatePrivacyAgree(this, true)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}