package com.eddie.autoscroll

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppEntry(val packageName: String, val label: String, val icon: ImageBitmap?)

object AppRepository {
    /** 只查詢有桌面圖示的 APP（對應 Manifest 的 queries），不需要 QUERY_ALL_PACKAGES。 */
    suspend fun loadLaunchable(context: Context): List<AppEntry> = withContext(Dispatchers.Default) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .asSequence()
            .map { it.activityInfo.packageName to it }
            .filter { it.first != context.packageName }
            .distinctBy { it.first }
            .map { (pkg, ri) ->
                AppEntry(
                    pkg, ri.loadLabel(pm).toString(),
                    runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                )
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }
}
