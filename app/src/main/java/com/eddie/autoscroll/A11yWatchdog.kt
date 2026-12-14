package com.eddie.autoscroll

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager

/**
 * 無障礙服務「開關是開的，但服務被系統強制中斷」的自動修復（2026-12-14）。
 *
 * HyperOS 清背景／相機記憶體最佳化會直接殺掉 APP 行程，Android 隨後把服務列為
 * Crashed services、不再綁定：設定頁開關仍是開的，但服務沒有在跑，打開 APP 也沒用，
 * 只有手動「關掉再打開」才會重新綁定。
 *
 * 做法（與獎勵廣告守衛 A11yWatchdog 相同）：鬧鐘每 [INTERVAL_MILLIS]（以及每次行程啟動後
 * [FIRST_CHECK_MILLIS]）喚醒檢查；開關開著卻沒連上，就在使用者用 adb 授權過
 * WRITE_SECURE_SETTINGS 時把該項目關掉再打開，沒授權則發通知請使用者手動處理。
 *
 * 互相救援：[PARTNERS]（獎勵廣告守衛）被殺時也一起重新綁定。被「強制停止」的 APP
 * 連鬧鐘都會被清掉，自己救不了自己，只能靠另一個 APP。
 *
 * 絕不打開使用者自己關掉的服務：只處理「設定裡是開的」項目，且只加回本次自己拿掉的項目。
 */
object A11yWatchdog {

    private const val TAG = "A11yWatchdog"
    const val ACTION_CHECK = "com.eddie.autoscroll.action.A11Y_WATCHDOG"
    const val INTERVAL_MILLIS = 15L * 60_000L
    const val FIRST_CHECK_MILLIS = 20_000L

    /** 剛啟動的服務給系統綁定的時間，超過才算卡住。 */
    const val GRACE_MILLIS = 6_000L

    /** 關掉與打開之間的間隔，讓系統兩次寫入都看得到。 */
    const val TOGGLE_GAP_MILLIS = 1_500L

    private const val CHANNEL_ID = "a11y_watchdog"
    private const val NOTIFICATION_ID = 7312

    /** 也要幫忙救的其他自用 APP 無障礙服務。 */
    val PARTNERS = listOf(
        ComponentName("com.rewardadguard.app", "com.rewardadguard.app.service.RewardAdAccessibilityService")
    )

    enum class Result { OK, RETOGGLED, NOTIFIED, FAILED }

    fun own(context: Context) = ComponentName(context, AutoScrollService::class.java)

    // ---- 純函式（單元測試用；用字串而非 ComponentName，JVM 測試裡 ComponentName 是空殼） ----

    /** 服務名稱：完整（pkg/pkg.Cls）與簡寫（pkg/.Cls）兩種寫法都要認得。 */
    data class Svc(val full: String, val short: String)

    fun svc(cn: ComponentName) = Svc(cn.flattenToString(), cn.flattenToShortString())

    fun entries(raw: String?): List<String> =
        raw.orEmpty().split(':').map { it.trim() }.filter { it.isNotEmpty() }

    fun matches(entry: String, s: Svc): Boolean = entry.equals(s.full, true) || entry.equals(s.short, true)

    fun isListed(raw: String?, s: Svc): Boolean = entries(raw).any { matches(it, s) }

    /** [raw] 拿掉 [remove] 裡所有服務。 */
    fun without(raw: String?, remove: Collection<Svc>): String =
        entries(raw).filter { e -> remove.none { matches(e, it) } }.joinToString(":")

    /** [raw] 補上目前不在清單裡的 [add]，其他項目原樣保留。 */
    fun withAdded(raw: String?, add: Collection<Svc>): String {
        val list = entries(raw).toMutableList()
        add.filter { s -> list.none { matches(it, s) } }.forEach { list += it.full }
        return list.joinToString(":")
    }

    /** 開關開著（在 [raw] 裡）但沒連上的服務。 */
    fun stalled(raw: String?, candidates: Collection<Svc>, connected: (Svc) -> Boolean): List<Svc> =
        candidates.filter { isListed(raw, it) && !connected(it) }

    // ---- 系統狀態 ----

    fun enabledRaw(context: Context): String? = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    }.getOrNull()

    fun isEnabled(context: Context): Boolean = isListed(enabledRaw(context), svc(own(context)))

    fun canWriteSecureSettings(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** 系統目前「真的綁定中」的服務；被列為 Crashed 的不會在這裡。讀不到時回傳 null。 */
    private fun boundServices(context: Context): Set<ComponentName>? = runCatching {
        val am = context.getSystemService(AccessibilityManager::class.java) ?: return null
        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .mapNotNull { info -> info.resolveInfo?.serviceInfo?.let { ComponentName(it.packageName, it.name) } }
            .toSet()
    }.getOrNull()

    private fun connectedFn(context: Context): (Svc) -> Boolean {
        val own = svc(own(context))
        val bound = boundServices(context)?.map { svc(it) }
        return { s ->
            if (s == own) AutoScrollService.instance != null
            // 讀不到系統清單時當作已連上：寧可不救，也不要誤把正常的服務關掉再打開。
            else bound?.contains(s) ?: true
        }
    }

    // ---- 排程與檢查 ----

    /** 設定下一次檢查（取代先前的）。 */
    fun schedule(context: Context, delayMillis: Long = INTERVAL_MILLIS) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val operation = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, A11yWatchdogReceiver::class.java).setAction(ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching {
            alarms.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMillis, operation
            )
        }.onFailure { Log.w(TAG, "watchdog alarm not set", it) }
    }

    /** 會阻塞（含等待），必須在背景執行緒呼叫。 */
    @Synchronized
    fun check(context: Context, graceMillis: Long = GRACE_MILLIS): Result {
        val candidates = (listOf(own(context)) + PARTNERS).map { svc(it) }
        if (stalled(enabledRaw(context), candidates, connectedFn(context)).isEmpty()) return Result.OK
        // 可能是剛被鬧鐘喚醒的行程，先讓系統把服務綁上去再判斷。
        if (graceMillis > 0) Thread.sleep(graceMillis)
        val stuck = stalled(enabledRaw(context), candidates, connectedFn(context))
        if (stuck.isEmpty()) return Result.OK
        Log.w(TAG, "enabled but not connected: ${stuck.joinToString { it.short }}")
        if (canWriteSecureSettings(context)) {
            if (retoggle(context, stuck)) return Result.RETOGGLED
        }
        // 夥伴 APP 的通知由它自己的 watchdog 發；這裡只提醒自己的。
        if (svc(own(context)) in stuck) { notifyUser(context); return Result.NOTIFIED }
        return Result.FAILED
    }

    private fun retoggle(context: Context, stuck: List<Svc>): Boolean {
        val resolver = context.contentResolver
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        return runCatching {
            Settings.Secure.putString(resolver, key, without(Settings.Secure.getString(resolver, key), stuck))
            Thread.sleep(TOGGLE_GAP_MILLIS)
            // 以「目前內容＋補回自己拿掉的」寫回，不覆蓋其間別人的變更；
            // 兩個 APP 同時修時可能互蓋，所以寫完再確認，最多補三次。
            repeat(3) {
                val now = Settings.Secure.getString(resolver, key)
                if (stuck.all { isListed(now, it) }) return@runCatching true
                Settings.Secure.putString(resolver, key, withAdded(now, stuck))
                Thread.sleep(300)
            }
            stuck.all { isListed(Settings.Secure.getString(resolver, key), it) }
        }.onFailure { Log.w(TAG, "retoggle failed", it) }.getOrDefault(false).also {
            Log.w(TAG, "retoggle ${stuck.joinToString { c -> c.short }} ok=$it")
        }
    }

    private fun notifyUser(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "無障礙服務中斷", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Auto Scroll 被系統關掉、無障礙服務沒連上時通知"
                }
            )
        }
        val open = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "無障礙開關是開的，但服務被系統強制中斷了。請到無障礙設定把 Auto Scroll 關掉再打開。"
        val n = android.app.Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Auto Scroll 已停止運作")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, n) }
    }

    fun clearNotice(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }
}

/** watchdog 鬧鐘：檢查後設定下一次。 */
class A11yWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != A11yWatchdog.ACTION_CHECK) return
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                runCatching { A11yWatchdog.check(app) }.onFailure { Log.w("A11yWatchdog", "check failed", it) }
            } finally {
                A11yWatchdog.schedule(app)
                pending.finish()
            }
        }.start()
    }
}
