package com.eddie.autoscroll

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class Mode { GLOBAL, TARGET_APP }
enum class Direction { UP, DOWN, LEFT, RIGHT, UP_DOWN }  // UP_DOWN = 上下往返：往上 N 次再往下 N 次

/** 所有可調整設定；loopCount / autoStopMinutes 為 0 代表不限制。 */
data class ScrollSettings(
    val mode: Mode = Mode.GLOBAL,
    val allowedApps: Set<String> = emptySet(),
    val direction: Direction = Direction.UP,
    val distancePercent: Int = 50,      // 滑動距離：螢幕長/寬的百分比
    val swipeDurationMs: Int = 400,     // 滑動速度：單次手勢時間，越小越快
    val pauseMs: Int = 3000,            // 每次滑動後的停頓時間
    val loopCount: Int = 0,             // 循環（滑動）次數，0 = 無限
    val randomMode: Boolean = false,    // 隨機化距離、停頓與起點
    val autoStopMinutes: Int = 0,       // 自動停止時間（分），0 = 不限
    val crossAppInGlobal: Boolean = true, // 全域模式：切換 APP 後是否繼續
    val pingPongCount: Int = 5,         // 往返模式：每個方向連續滑動幾次
)

private val Context.dataStore by preferencesDataStore("auto_scroll_settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val mode = stringPreferencesKey("mode")
        val apps = stringSetPreferencesKey("allowed_apps")
        val direction = stringPreferencesKey("direction")
        val distance = intPreferencesKey("distance_percent")
        val duration = intPreferencesKey("swipe_duration_ms")
        val pause = intPreferencesKey("pause_ms")
        val loops = intPreferencesKey("loop_count")
        val random = booleanPreferencesKey("random_mode")
        val autoStop = intPreferencesKey("auto_stop_minutes")
        val cross = booleanPreferencesKey("cross_app_global")
        val pingPong = intPreferencesKey("ping_pong_count")
    }

    val flow: Flow<ScrollSettings> = context.dataStore.data.map { p ->
        val d = ScrollSettings()
        ScrollSettings(
            mode = p[K.mode]?.let { runCatching { Mode.valueOf(it) }.getOrNull() } ?: d.mode,
            allowedApps = p[K.apps] ?: d.allowedApps,
            direction = p[K.direction]?.let { runCatching { Direction.valueOf(it) }.getOrNull() } ?: d.direction,
            distancePercent = p[K.distance] ?: d.distancePercent,
            swipeDurationMs = p[K.duration] ?: d.swipeDurationMs,
            pauseMs = p[K.pause] ?: d.pauseMs,
            loopCount = p[K.loops] ?: d.loopCount,
            randomMode = p[K.random] ?: d.randomMode,
            autoStopMinutes = p[K.autoStop] ?: d.autoStopMinutes,
            crossAppInGlobal = p[K.cross] ?: d.crossAppInGlobal,
            pingPongCount = p[K.pingPong] ?: d.pingPongCount,
        )
    }

    suspend fun snapshot(): ScrollSettings = flow.first()

    suspend fun update(transform: (ScrollSettings) -> ScrollSettings) {
        val n = transform(snapshot())
        context.dataStore.edit { p ->
            p[K.mode] = n.mode.name
            p[K.apps] = n.allowedApps
            p[K.direction] = n.direction.name
            p[K.distance] = n.distancePercent
            p[K.duration] = n.swipeDurationMs
            p[K.pause] = n.pauseMs
            p[K.loops] = n.loopCount
            p[K.random] = n.randomMode
            p[K.autoStop] = n.autoStopMinutes
            p[K.cross] = n.crossAppInGlobal
            p[K.pingPong] = n.pingPongCount
        }
    }
}
