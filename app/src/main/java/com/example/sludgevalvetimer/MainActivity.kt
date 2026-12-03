package com.example.sludgevalvetimer

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ===== 設定：バルブ一覧と1行あたりの個数（台数が違う場合はここだけ変更） =====
private val VALVES = listOf(
    "x1", "x2", "x3", "x4", "x5", "x6",
    "y1", "y2", "y3", "y4", "y5", "y6",
)
private const val COLUMNS = 6          // 1行に並べる個数
private const val DEFAULT_CYCLE_MIN = 3 // 初期サイクル(分)
private const val WARN_BEFORE_MS = 10_000L // 切替の何ミリ秒前に予告音を鳴らすか

// ===== 色 =====
private val ColBg = Color(0xFF101418)
private val ColCard = Color(0xFF1C232B)
private val ColOff = Color(0xFF3A444F)
private val ColRed = Color(0xFFFF2D2D)
private val ColAmber = Color(0xFFFFB300)
private val ColGreen = Color(0xFF2E9E4F)
private val ColText = Color(0xFFEFF3F7)
private val ColSub = Color(0xFF9AA7B4)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(color = ColBg, modifier = Modifier.fillMaxSize()) {
                    ValveGuideScreen()
                }
            }
        }
    }
}

private fun beep(tone: Int, ms: Int) {
    try {
        val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
        tg.startTone(tone, ms)
        Handler(Looper.getMainLooper()).postDelayed({ tg.release() }, ms + 300L)
    } catch (_: Exception) {
    }
}

private fun fmtMS(ms: Long): String {
    val s = ms / 1000
    return "%02d分%02d秒".format(s / 60, s % 60)
}

private fun fmtHMS(ms: Long): String {
    val s = ms / 1000
    return "%02d時間%02d分%02d秒".format(s / 3600, (s % 3600) / 60, s % 60)
}

@Composable
fun ValveGuideScreen() {
    val n = VALVES.size
    var startIndex by rememberSaveable { mutableIntStateOf(0) }
    var cycleMin by rememberSaveable { mutableIntStateOf(DEFAULT_CYCLE_MIN) }
    var startedAt by rememberSaveable { mutableLongStateOf(-1L) } // -1 = 停止中
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var showStopDialog by remember { mutableStateOf(false) }
    val running = startedAt >= 0

    // 動作中は画面を消灯させない
    val view = LocalView.current
    DisposableEffect(running) {
        view.keepScreenOn = running
        onDispose { view.keepScreenOn = false }
    }

    // 時刻の更新(端末の経過時間基準なのでズレにくい)
    LaunchedEffect(running) {
        while (running) {
            now = SystemClock.elapsedRealtime()
            delay(200)
        }
    }

    val cycleMs = cycleMin * 60_000L
    val elapsed = if (running) (now - startedAt).coerceAtLeast(0L) else 0L
    val step = (elapsed / cycleMs).toInt()
    val current = if (running) (startIndex + step) % n else -1
    val next = if (running) (current + 1) % n else startIndex
    val inCycle = elapsed % cycleMs
    val remaining = cycleMs - inCycle
    val warn = running && cycleMs > WARN_BEFORE_MS * 2 && remaining <= WARN_BEFORE_MS

    // 音：切替時は長め、切替10秒前は短い予告音
    LaunchedEffect(step, running) {
        if (running && step > 0) beep(ToneGenerator.TONE_PROP_BEEP2, 700)
    }
    LaunchedEffect(warn) {
        if (warn) beep(ToneGenerator.TONE_PROP_BEEP, 200)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ---- 現在のバルブ表示 ----
        Card(colors = CardDefaults.cardColors(containerColor = ColCard), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (running) "いま開けるバルブ" else "待機中（開始バルブ）", color = ColSub, fontSize = 14.sp)
                        Text(
                            VALVES[if (running) current else startIndex],
                            color = if (running) ColRed else ColSub,
                            fontSize = 88.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 92.sp,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("次のバルブ", color = ColSub, fontSize = 14.sp)
                        Text(
                            VALVES[next],
                            color = ColAmber,
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Text(
                    "開時間  " + fmtMS(inCycle),
                    color = ColText, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                )
                LinearProgressIndicator(
                    progress = { if (running) inCycle.toFloat() / cycleMs else 0f },
                    modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
                    color = if (warn) ColAmber else ColRed,
                    trackColor = ColOff,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "残り " + (if (running) fmtMS(remaining) else "--分--秒"),
                        color = if (warn) ColAmber else ColSub,
                        fontSize = 18.sp,
                        fontWeight = if (warn) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        "合計 " + fmtHMS(elapsed),
                        color = ColSub, fontSize = 18.sp, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }

        // ---- バルブ一覧 ----
        Card(colors = CardDefaults.cardColors(containerColor = ColCard), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VALVES.indices.chunked(COLUMNS).forEach { rowIdx ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowIdx.forEach { i ->
                            val st = when {
                                i == current -> 2
                                i == next -> 1
                                else -> 0
                            }
                            ValveDot(VALVES[i], st, Modifier.weight(1f))
                        }
                        repeat(COLUMNS - rowIdx.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Legend(ColRed, "開ける")
                    Legend(ColAmber, "次")
                    Legend(ColOff, "その他")
                }
            }
        }

        // ---- 設定 ----
        Card(colors = CardDefaults.cardColors(containerColor = ColCard), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("開始バルブ", color = ColText, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Picker(
                        label = VALVES[startIndex],
                        enabled = !running,
                        items = VALVES.indices.toList(),
                        itemLabel = { VALVES[it] },
                        onSelect = { startIndex = it },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("サイクル", color = ColText, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    Picker(
                        label = "$cycleMin 分",
                        enabled = !running,
                        items = (1..60).toList(),
                        itemLabel = { "$it 分" },
                        onSelect = { cycleMin = it },
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // ---- 開始/停止 ----
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { startedAt = SystemClock.elapsedRealtime(); now = startedAt },
                enabled = !running,
                colors = ButtonDefaults.buttonColors(containerColor = ColGreen, disabledContainerColor = ColOff),
                modifier = Modifier.weight(1f).height(64.dp),
            ) { Text("開始", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White) }
            Button(
                onClick = { showStopDialog = true },
                enabled = running,
                colors = ButtonDefaults.buttonColors(containerColor = ColRed, disabledContainerColor = ColOff),
                modifier = Modifier.weight(1f).height(64.dp),
            ) { Text("停止", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White) }
        }
    }

    // 誤タップ防止の確認
    if (showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            title = { Text("停止しますか？") },
            text = { Text("経過時間はリセットされます。") },
            confirmButton = {
                TextButton(onClick = { startedAt = -1L; showStopDialog = false }) { Text("停止する") }
            },
            dismissButton = {
                TextButton(onClick = { showStopDialog = false }) { Text("続ける") }
            },
        )
    }
}

/** state: 0=その他 1=次 2=現在 */
@Composable
private fun ValveDot(label: String, state: Int, modifier: Modifier = Modifier) {
    val bg = if (state == 2) ColRed else ColOff
    var m = modifier.aspectRatio(1f).clip(CircleShape).background(bg)
    if (state == 1) m = m.border(BorderStroke(4.dp, ColAmber), CircleShape)
    if (state == 2) m = m.border(BorderStroke(3.dp, Color.White), CircleShape)
    Box(m, contentAlignment = Alignment.Center) {
        Text(
            label,
            color = if (state == 0) ColSub else Color.White,
            fontSize = 15.sp,
            fontWeight = if (state == 0) FontWeight.Normal else FontWeight.Bold,
        )
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, color = ColSub, fontSize = 12.sp)
    }
}

@Composable
private fun <T> Picker(
    label: String,
    enabled: Boolean,
    items: List<T>,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled) {
            Text("$label ▼", fontSize = 20.sp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach {
                DropdownMenuItem(
                    text = { Text(itemLabel(it), fontSize = 20.sp) },
                    onClick = { onSelect(it); open = false },
                )
            }
        }
    }
}