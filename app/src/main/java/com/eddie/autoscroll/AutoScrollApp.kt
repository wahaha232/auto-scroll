package com.eddie.autoscroll

import android.app.Application

class AutoScrollApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 任何行程啟動（鬧鐘、使用者打開 APP）都重設檢查，系統殺掉服務後能自動重新綁定。
        A11yWatchdog.schedule(this, A11yWatchdog.FIRST_CHECK_MILLIS)
    }
}
