package com.eddie.autoscroll

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 懸浮控制面板。使用 TYPE_ACCESSIBILITY_OVERLAY，不需要「顯示在其他應用程式上層」權限。
 * 長按 ▶ 開始、單擊 ■ 停止；⠿ 拖曳；✕ 隱藏（回到本 APP 可再顯示）。
 */
class OverlayPanel(private val service: AutoScrollService) {
    private val wm = service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 300 }

    private val dp = service.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private val status = TextView(service).apply {
        setTextColor(Color.WHITE); textSize = 12f; setPadding(px(8), 0, px(8), 0)
    }
    private val toggle = TextView(service).apply {
        textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setPadding(px(12), px(6), px(12), px(6)); contentDescription = "auto_scroll_toggle"
    }
    private val handle = TextView(service).apply {
        text = "⠿"; textSize = 22f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
        setPadding(px(10), px(6), px(10), px(6)); contentDescription = "auto_scroll_handle"
    }
    private val close = TextView(service).apply {
        text = "✕"; textSize = 18f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
        setPadding(px(10), px(6), px(10), px(6)); contentDescription = "auto_scroll_close"
    }
    private val root = LinearLayout(service).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { cornerRadius = px(24).toFloat(); setColor(Color.argb(220, 33, 33, 33)) }
        addView(handle); addView(toggle); addView(status); addView(close)
    }

    private var attached = false
    private var watch: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main.immediate)

    init {
        // 開始必須「長按」▶：其他無障礙 APP（例如獎勵廣告守衛用 OCR 把 ▶ 當成「下一則」）
        // 會注入約 60ms 的點擊手勢，單擊就啟動會造成無預警開始滑動。停止維持單擊，方便緊急停止。
        toggle.setOnClickListener {
            if (ServiceState.running.value) service.stop(StopReason.USER)
            else status.text = "長按 ▶ 開始"
        }
        toggle.setOnLongClickListener {
            if (!ServiceState.running.value) {
                service.start()?.let { Toast.makeText(service, it, Toast.LENGTH_SHORT).show() }
            }
            true
        }
        close.setOnClickListener { hide() }
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = params.x; sy = params.y; tx = e.rawX; ty = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    params.x = sx + (e.rawX - tx).toInt(); params.y = sy + (e.rawY - ty).toInt()
                    if (attached) wm.updateViewLayout(root, params)
                }
            }
            true
        }
    }

    fun show() {
        if (!attached) { wm.addView(root, params); attached = true }
        watch?.cancel()
        watch = scope.launch {
            combine(ServiceState.running, ServiceState.message, ServiceState.swipeCount) { r, m, c -> Triple(r, m, c) }
                .collect { (r, m, c) ->
                    toggle.text = if (r) "■" else "▶"
                    status.text = if (r) "第 $c 次" else m.take(20)
                }
        }
    }

    fun hide() {
        watch?.cancel()
        if (attached) { runCatching { wm.removeView(root) }; attached = false }
    }
}
