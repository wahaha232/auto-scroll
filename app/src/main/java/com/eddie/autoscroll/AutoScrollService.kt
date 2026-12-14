package com.eddie.autoscroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Path
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.resume
import kotlin.random.Random

/** Service 與介面共用的狀態。 */
object ServiceState {
    val connected = MutableStateFlow(false)
    val running = MutableStateFlow(false)
    val foreground = MutableStateFlow<String?>(null)
    val message = MutableStateFlow("尚未啟動")
    val swipeCount = MutableStateFlow(0)
}

class AutoScrollService : AccessibilityService() {

    // 任何協程例外只記錄、不讓行程崩潰（崩潰會讓系統把服務列為 Crashed，開關開著卻不再綁定）。
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "coroutine failed", e) }
    )
    private lateinit var repo: SettingsRepository
    private var overlay: OverlayPanel? = null
    private var job: Job? = null
    private var startPkg: String? = null
    @Volatile private var settings = ScrollSettings()
    private var ignored: Set<String> = emptySet()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) stop(StopReason.SCREEN_OFF)
        }
    }

    override fun onServiceConnected() {
        Log.i(TAG, "service connected")
        instance = this
        repo = SettingsRepository(applicationContext)
        ServiceState.connected.value = true
        ServiceState.message.value = "待命中"
        refreshIgnored()
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        scope.launch { repo.flow.collect { settings = it } }
        // 不自動顯示：服務常被系統殺掉後自動重連（例如 MIUI 清背景），
        // 若在這裡 show() 面板會無預警跳出來待命。只有在 APP 內按「顯示懸浮面板」才出現。
        overlay = OverlayPanel(this)
        A11yWatchdog.clearNotice(this)
        A11yWatchdog.schedule(this)
    }

    /** 本 APP、系統介面、輸入法的視窗不算「前景 APP」。 */
    private fun refreshIgnored() {
        val imes = runCatching {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.map { it.packageName }
        }.getOrDefault(emptyList())
        ignored = (imes + listOf(packageName, "com.android.systemui", "android")).toSet()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching { handleEvent(event) }.onFailure { Log.e(TAG, "event failed", it) }
    }

    private fun handleEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignored) return
        ServiceState.foreground.value = pkg
        Log.i(TAG, "foreground=$pkg running=${job?.isActive == true}")
        if (job?.isActive == true && !ForegroundPolicy.canContinue(settings, pkg, startPkg)) {
            stop(StopReason.APP_SWITCHED)
        }
    }

    /** 回傳 null = 成功啟動；否則為失敗原因。 */
    fun start(): String? {
        if (job?.isActive == true) return "已在執行中"
        val s = settings
        val fg = ServiceState.foreground.value
        if (!ForegroundPolicy.canStart(s, fg)) {
            val msg = if (s.mode == Mode.TARGET_APP && s.allowedApps.isEmpty()) "尚未勾選任何 APP"
            else "此 APP 不在允許清單"
            ServiceState.message.value = msg
            return msg
        }
        if (isScreenOffOrLocked()) {
            ServiceState.message.value = "螢幕鎖定中"
            return "螢幕鎖定中"
        }
        startPkg = fg
        Log.i(TAG, "start mode=${s.mode} fg=$fg")
        ServiceState.swipeCount.value = 0
        ServiceState.running.value = true
        ServiceState.message.value = "執行中"
        job = scope.launch { runLoop(s) }
        return null
    }

    fun stop(reason: StopReason) {
        val wasRunning = job?.isActive == true || ServiceState.running.value
        Log.i(TAG, "stop reason=${reason.name} wasRunning=$wasRunning")
        job?.cancel()
        job = null
        ServiceState.running.value = false
        if (wasRunning) ServiceState.message.value = reason.label
    }

    private fun isScreenOffOrLocked(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        return !pm.isInteractive || km.isKeyguardLocked
    }

    private suspend fun runLoop(s: ScrollSettings) {
        val begin = SystemClock.elapsedRealtime()
        var cycles = 0
        var failures = 0
        while (currentCoroutineContext().isActive) {
            if (s.autoStopMinutes > 0 && SystemClock.elapsedRealtime() - begin >= s.autoStopMinutes * 60_000L) {
                stop(StopReason.AUTO_TIME); return
            }
            if (s.loopCount > 0 && cycles >= s.loopCount) { stop(StopReason.LOOPS_DONE); return }
            if (isScreenOffOrLocked()) { stop(StopReason.SCREEN_OFF); return }
            if (!ForegroundPolicy.canContinue(s, ServiceState.foreground.value, startPkg)) {
                stop(StopReason.APP_SWITCHED); return
            }
            val dir = effectiveDirection(s, cycles)
            val ok = swipeOnce(s, dir)
            Log.d(TAG, "swipe ok=$ok n=${cycles + 1} dir=$dir")
            if (ok) {
                failures = 0; cycles++; ServiceState.swipeCount.value = cycles
            } else if (++failures >= 3) {
                stop(StopReason.GESTURE_FAILED); return
            }
            val pause = if (s.randomMode) (s.pauseMs * Random.nextDouble(0.7, 1.3)).toLong() else s.pauseMs.toLong()
            delay(pause.coerceAtLeast(50))
        }
    }

    private suspend fun swipeOnce(s: ScrollSettings, dir: Direction): Boolean {
        val dm: DisplayMetrics = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val vertical = dir == Direction.UP || dir == Direction.DOWN
        val span = if (vertical) h else w
        var pct = s.distancePercent.coerceIn(10, 70) / 100f
        if (s.randomMode) pct = (pct * (0.8f + Random.nextFloat() * 0.4f)).coerceIn(0.1f, 0.7f)
        val dist = span * pct
        val jitter = if (s.randomMode) Random.nextFloat() * 0.1f - 0.05f else 0f
        val cx = w * (0.5f + jitter)
        val cy = h * (0.5f + jitter)
        // UP = 內容往上捲 = 手指由下往上
        val path = Path()
        when (dir) {
            Direction.UP, Direction.UP_DOWN -> { path.moveTo(cx, cy + dist / 2); path.lineTo(cx, cy - dist / 2) }
            Direction.DOWN -> { path.moveTo(cx, cy - dist / 2); path.lineTo(cx, cy + dist / 2) }
            Direction.LEFT -> { path.moveTo(cx + dist / 2, cy); path.lineTo(cx - dist / 2, cy) }
            Direction.RIGHT -> { path.moveTo(cx - dist / 2, cy); path.lineTo(cx + dist / 2, cy) }
        }
        val duration = s.swipeDurationMs.coerceIn(50, 3000).toLong()
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build()
        return suspendCancellableCoroutine { cont ->
            val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
            if (!accepted && cont.isActive) cont.resume(false)
        }
    }

    fun setPanelVisible(visible: Boolean) {
        runCatching { if (visible) overlay?.show() else overlay?.hide() }.onFailure { Log.e(TAG, "panel failed", it) }
    }

    override fun onInterrupt() { stop(StopReason.SERVICE_LOST) }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "service unbind")
        stop(StopReason.SERVICE_LOST)
        ServiceState.connected.value = false
        ServiceState.message.value = "無障礙服務未啟用"
        overlay?.hide(); overlay = null
        runCatching { unregisterReceiver(screenReceiver) }
        instance = null
        scope.cancel()
        return super.onUnbind(intent)
    }

    companion object {
        const val TAG = "AutoScroll"
        @Volatile var instance: AutoScrollService? = null
            private set
    }
}
