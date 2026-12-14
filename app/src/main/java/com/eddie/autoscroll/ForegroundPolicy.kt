package com.eddie.autoscroll

/** 純邏輯：依模式判斷「目前前景 APP 是否允許滑動」，方便單元測試。 */
object ForegroundPolicy {
    /** 要按下開始時是否允許。pkg 為 null（尚未偵測到前景）時，全域模式放行，指定模式拒絕。 */
    fun canStart(s: ScrollSettings, pkg: String?): Boolean = when (s.mode) {
        Mode.GLOBAL -> true
        Mode.TARGET_APP -> pkg != null && pkg in s.allowedApps
    }

    /** 執行中前景切換到 pkg 後，是否可以繼續。startPkg = 開始當下的前景 APP。 */
    fun canContinue(s: ScrollSettings, pkg: String?, startPkg: String?): Boolean = when (s.mode) {
        Mode.GLOBAL -> s.crossAppInGlobal || pkg == null || startPkg == null || pkg == startPkg
        Mode.TARGET_APP -> pkg != null && pkg in s.allowedApps
    }
}

/** 往返模式：第 0..N-1 次往上、N..2N-1 次往下，如此循環；其他方向原樣回傳。 */
fun effectiveDirection(s: ScrollSettings, swipeIndex: Int): Direction {
    if (s.direction != Direction.UP_DOWN) return s.direction
    val n = s.pingPongCount.coerceAtLeast(1)
    return if ((swipeIndex / n) % 2 == 0) Direction.UP else Direction.DOWN
}

enum class StopReason(val label: String) {
    USER("已手動停止"),
    LOOPS_DONE("已完成設定的循環次數"),
    AUTO_TIME("已達自動停止時間"),
    APP_SWITCHED("切換到不允許的 APP，已停止"),
    SCREEN_OFF("螢幕關閉或鎖定，已停止"),
    SERVICE_LOST("無障礙服務中斷，已停止"),
    GESTURE_FAILED("手勢連續失敗，已停止"),
}
