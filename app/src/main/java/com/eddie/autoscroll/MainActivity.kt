package com.eddie.autoscroll

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var repo: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = SettingsRepository(applicationContext)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Root() } } }
    }

    @Composable
    private fun Root() {
        var picker by remember { mutableStateOf(false) }
        val settings by repo.flow.collectAsStateWithLifecycle(ScrollSettings())
        val scope = rememberCoroutineScope()
        val update: (ScrollSettings.() -> ScrollSettings) -> Unit = { f -> scope.launch { repo.update { it.f() } } }
        if (picker) {
            BackHandler { picker = false }
            AppPicker(settings.allowedApps, onBack = { picker = false }) { pkg, on ->
                update { copy(allowedApps = if (on) allowedApps + pkg else allowedApps - pkg) }
            }
        } else {
            Home(settings, update, openPicker = { picker = true })
        }
    }

    @Composable
    private fun Home(s: ScrollSettings, update: (ScrollSettings.() -> ScrollSettings) -> Unit, openPicker: () -> Unit) {
        val connected by ServiceState.connected.collectAsStateWithLifecycle()
        val running by ServiceState.running.collectAsStateWithLifecycle()
        val message by ServiceState.message.collectAsStateWithLifecycle()
        val count by ServiceState.swipeCount.collectAsStateWithLifecycle()
        var switchOn by remember { mutableStateOf(A11yWatchdog.isEnabled(applicationContext)) }
        var canFix by remember { mutableStateOf(A11yWatchdog.canWriteSecureSettings(applicationContext)) }
        var fixing by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) {
            while (true) {
                switchOn = A11yWatchdog.isEnabled(applicationContext)
                canFix = A11yWatchdog.canWriteSecureSettings(applicationContext)
                delay(2_000)
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Auto Scroll", style = MaterialTheme.typography.headlineMedium)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when {
                            connected -> "無障礙服務：已啟用"
                            switchOn -> "無障礙服務：開關開著，但已被系統強制中斷"
                            else -> "無障礙服務：未啟用"
                        }
                    )
                    Text("狀態：$message" + if (running) "（第 $count 次）" else "")
                    if (!connected && switchOn) {
                        if (canFix) {
                            Button(enabled = !fixing, onClick = {
                                fixing = true
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { A11yWatchdog.check(applicationContext, graceMillis = 0) }
                                    fixing = false
                                    val msg = when (r) {
                                        A11yWatchdog.Result.RETOGGLED -> "已重新啟動無障礙服務"
                                        A11yWatchdog.Result.OK -> "服務已連上"
                                        else -> "自動修復失敗，請到無障礙設定關掉再打開"
                                    }
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                }
                            }) { Text(if (fixing) "修復中…" else "立即修復") }
                            Text("背景每 15 分鐘也會自動檢查並修復（含獎勵廣告守衛）。", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("前往無障礙設定（關掉再打開）") }
                            Text(
                                "被系統（例如 HyperOS 清背景）殺掉後，Android 不會自動重新連上。用電腦執行一次\n" +
                                    "adb shell pm grant com.eddie.autoscroll android.permission.WRITE_SECURE_SETTINGS\n" +
                                    "之後 APP 會自動關掉再打開來修復。",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    } else if (!connected) {
                        Button(onClick = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("前往開啟無障礙服務") }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { AutoScrollService.instance?.setPanelVisible(true) }) { Text("顯示懸浮面板") }
                            OutlinedButton(onClick = { AutoScrollService.instance?.setPanelVisible(false) }) { Text("隱藏面板") }
                        }
                        Text("懸浮面板不會自己出現，要用時先按「顯示懸浮面板」。開始前請切到想滑動的 APP，再「長按」懸浮面板的 ▶ 開始（單擊不會啟動，避免被其他 APP 誤觸）；按 ■ 停止。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Text("操作模式", style = MaterialTheme.typography.titleMedium)
            ChoiceRow(listOf(Mode.GLOBAL to "全域模式", Mode.TARGET_APP to "指定 APP 模式"), s.mode) { update { copy(mode = it) } }
            if (s.mode == Mode.GLOBAL) {
                SwitchRow("切換到其他 APP 後繼續滑動", s.crossAppInGlobal) { update { copy(crossAppInGlobal = it) } }
            } else {
                Button(onClick = openPicker) { Text("選擇允許的 APP（已選 ${s.allowedApps.size}）") }
                Text("只有前景 APP 在清單內才會滑動；切到清單外會立即停止，返回後需手動長按 ▶ 才會繼續。", style = MaterialTheme.typography.bodySmall)
            }

            Text("滑動方向", style = MaterialTheme.typography.titleMedium)
            ChoiceRow(
                listOf(Direction.UP to "上", Direction.DOWN to "下", Direction.LEFT to "左", Direction.RIGHT to "右", Direction.UP_DOWN to "上下往返"),
                s.direction
            ) { update { copy(direction = it) } }

            if (s.direction == Direction.UP_DOWN) {
                IntSlider("往返：每個方向連續滑動", s.pingPongCount, 1..50, " 次") { update { copy(pingPongCount = it) } }
            }
            IntSlider("滑動距離", s.distancePercent, 10..70, "% 螢幕") { update { copy(distancePercent = it) } }
            IntSlider("滑動速度（手勢時間，越小越快）", s.swipeDurationMs, 100..2000, " ms", step = 50) { update { copy(swipeDurationMs = it) } }
            IntSlider("停頓時間", s.pauseMs, 200..15000, " ms", step = 100) { update { copy(pauseMs = it) } }
            IntSlider("循環次數（0 = 無限）", s.loopCount, 0..500, " 次") { update { copy(loopCount = it) } }
            IntSlider("自動停止時間（0 = 不限）", s.autoStopMinutes, 0..180, " 分鐘") { update { copy(autoStopMinutes = it) } }
            SwitchRow("隨機模式（距離、停頓、起點略為隨機）", s.randomMode) { update { copy(randomMode = it) } }

            if (running) {
                Button(onClick = { AutoScrollService.instance?.stop(StopReason.USER) }, modifier = Modifier.fillMaxWidth()) { Text("停止") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    @Composable
    private fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (v, label) ->
                FilterChip(selected = v == selected, onClick = { onSelect(v) }, label = { Text(label) })
            }
        }
    }

    @Composable
    private fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f))
            Switch(checked = value, onCheckedChange = onChange)
        }
    }

    @Composable
    private fun IntSlider(label: String, value: Int, range: IntRange, unit: String, step: Int = 1, onChange: (Int) -> Unit) {
        // 拖曳中先用本地值，放開才寫入 DataStore
        var local by remember(value) { mutableFloatStateOf(value.toFloat()) }
        Column {
            Text("$label：${local.toInt()}$unit")
            val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
            Slider(
                value = local, onValueChange = { local = it },
                onValueChangeFinished = { onChange(local.toInt()) },
                valueRange = range.first.toFloat()..range.last.toFloat(), steps = steps
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AppPicker(selected: Set<String>, onBack: () -> Unit, onToggle: (String, Boolean) -> Unit) {
        var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
        var query by remember { mutableStateOf("") }
        LaunchedEffect(Unit) { apps = AppRepository.loadLaunchable(applicationContext) }
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ 返回") }
                Text("選擇允許的 APP（${selected.size}）", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("搜尋名稱或套件名稱") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            val list = apps
            if (list == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                val q = query.trim().lowercase()
                val shown = if (q.isEmpty()) list else list.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(shown, key = { it.packageName }) { app ->
                        val checked = app.packageName in selected
                        Row(
                            Modifier.fillMaxWidth().clickable { onToggle(app.packageName, !checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            app.icon?.let { Image(it, null, Modifier.size(40.dp)) } ?: Spacer(Modifier.size(40.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(app.label)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                            }
                            Checkbox(checked = checked, onCheckedChange = { onToggle(app.packageName, it) })
                        }
                    }
                }
            }
        }
    }
}
