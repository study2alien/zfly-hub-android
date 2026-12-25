package com.luckyme258.zflyhub

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 品牌是深色底（#0E1014），不跟着系统白天/黑夜翻：跟桌面端一致
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
    }
}
