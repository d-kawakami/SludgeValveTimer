package com.example.sludgevalvetimer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ===== 固定設定 =====
private val ROW_PREFIX = listOf("x", "y", "z")   // 行ごとの名前（最大3行: x1.. / y1.. / z1..）
private const val MAX_COLS = 8                    // 最大列数
private const val DEFAULT_ROWS = 2                // 初期値: 2行
private const val DEFAULT_COLS = 6                // 初期値: 6列（=12個）
private const val DEFAULT_CYCLE_MIN = 3           // 初期サイクル(分)
private const val WARN_BEFORE_MS = 10_000L        // 切替の何ミリ秒前に予告音を鳴らすか

// 音の高さ(Hz)。-1 は「2音交互（サイレン風）」。2000〜4000Hzは騒音の中でも通りやすい帯域
private val PITCHES = listOf(1000, 2000, 3000, 4000, -1)
private const val DEFAULT_PITCH = 3000
private const val DEFAULT_BEEPS = 3

// 音量（波形の振幅に掛ける係数。端末のアラーム音量に対する相対値）
private val VOLUMES = listOf(1.0f, 0.5f, 0.25f, 0.1f, 0f)
private val VOLUME_LABELS = listOf("最大", "大", "中", "小", "消音")
private const val DEFAULT_VOLUME_INDEX = 0

// バイブレーション: 0=オフ 1=弱(短め) 2=強(長め)
private val VIBE_LABELS = listOf("オフ", "弱", "強")
private const val DEFAULT_VIBE_INDEX = 0

private fun pitchLabel(hz: Int) = when (hz) {
    1000 -> "1000Hz 低"
    2000 -> "2000Hz 中"
    3000 -> "3000Hz 高"
    4000 -> "4000Hz 最高"
    else -> "2音交互"
}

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

/**
 * 矩形波のビープ音を自前で生成して鳴らす（アラーム音量）。
 * 矩形波は純音より耳に刺さりやすく、騒音下でも聞き取りやすい。
 * freq < 0 のときは 2000Hz / 3500Hz を交互に鳴らす。
 */
private fun playBeeps(freq: Int, count: Int, beepMs: Int, gapMs: Int, volume: Float) {
    if (volume <= 0f) return // 消音
    Thread {
        try {
            val rate = 44100
            val beepN = rate * beepMs / 1000
            val gapN = rate * gapMs / 1000
            val total = (beepN + gapN) * count
            val buf = ShortArray(total)
            val ramp = rate / 200 // 5msのフェード(クリック音防止)
            for (b in 0 until count) {
                val f = if (freq < 0) (if (b % 2 == 0) 2000 else 3500) else freq
                val period = rate.toDouble() / f
                val off = b * (beepN + gapN)
                for (i in 0 until beepN) {
                    val phase = (i % period) / period
                    val s = if (phase < 0.5) 1.0 else -1.0
                    val env = minOf(1.0, i.toDouble() / ramp, (beepN - i).toDouble() / ramp)
                    buf[off + i] = (s * env * 28000 * volume).toInt().toShort()
                }
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(total * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(buf, 0, total)
            track.play()
            Thread.sleep(total * 1000L / rate + 300)
            track.release()
        } catch (_: Exception) {
        }
    }.start()
}

/**
 * バイブレーション。pulses回、level=1は短め(250ms)、level=2は長め(700ms)で振動する。
 * 音量設定とは独立しており、消音でも動作する。
 * 権限(VIBRATE)が無い場合や振動非対応の端末では、何もせず終了する。
 */
@Suppress("DEPRECATION")
private fun vibrate(ctx: Context, level: Int, pulses: Int) {
    if (level <= 0) return
    try {
        val vib: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (!vib.hasVibrator()) return
        val onMs = if (level == 1) 250L else 700L
        val offMs = 200L
        // 波形パターン: [待ち, 振動, 休み, 振動, …]
        val t = LongArray(pulses * 2)
        for (i in 0 until pulses) {
            t[i * 2] = if (i == 0) 0L else offMs
            t[i * 2 + 1] = onMs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vib.vibrate(
                VibrationEffect.createWaveform(t, -1),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
            )
        } else {
            vib.vibrate(t, -1)
        }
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
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("valve_settings", Context.MODE_PRIVATE) }

    // ---- 保存される設定（次回起動時も復元） ----
    var rows by rememberSaveable { mutableIntStateOf(prefs.getInt("rows", DEFAULT_ROWS).coerceIn(1, ROW_PREFIX.size)) }
    var cols by rememberSaveable { mutableIntStateOf(prefs.getInt("cols", DEFAULT_COLS).coerceIn(1, MAX_COLS)) }
    var startIndex by rememberSaveable { mutableIntStateOf(prefs.getInt("startIndex", 0).coerceAtLeast(0)) }
    var cycleMin by rememberSaveable { mutableIntStateOf(prefs.getInt("cycleMin", DEFAULT_CYCLE_MIN).coerceIn(1, 60)) }
    var pitch by rememberSaveable {
        mutableIntStateOf(prefs.getInt("pitch", DEFAULT_PITCH).let { if (it in PITCHES) it else DEFAULT_PITCH })
    }
    var beeps by rememberSaveable { mutableIntStateOf(prefs.getInt("beeps", DEFAULT_BEEPS).coerceIn(1, 5)) }
    var volumeIdx by rememberSaveable {
        mutableIntStateOf(prefs.getInt("volumeIdx", DEFAULT_VOLUME_INDEX).coerceIn(0, VOLUMES.size - 1))
    }
    val volume = VOLUMES[volumeIdx]
    var vibeIdx by rememberSaveable {
        mutableIntStateOf(prefs.getInt("vibeIdx", DEFAULT_VIBE_INDEX).coerceIn(0, VIBE_LABELS.size - 1))
    }

    LaunchedEffect(rows, cols, startIndex, cycleMin, pitch, beeps, volumeIdx, vibeIdx) {
        prefs.edit()
            .putInt("rows", rows).putInt("cols", cols)
            .putInt("startIndex", startIndex).putInt("cycleMin", cycleMin)
            .putInt("pitch", pitch).putInt("beeps", beeps)
            .putInt("volumeIdx", volumeIdx).putInt("vibeIdx", vibeIdx)
            .apply()
    }

    // ---- バルブ一覧(行×列から生成。行優先: x1,x2,…,y1,y2,…) ----
    val valves = remember(rows, cols) {
        buildList { for (r in 0 until rows) for (c in 1..cols) add("${ROW_PREFIX[r]}$c") }
    }
    val n = valves.size
    val start = startIndex.coerceIn(0, n - 1)

    // ---- 実行状態 ----
    var startedAt by rememberSaveable { mutableLongStateOf(-1L) } // -1 = 停止中
    var lastBeepStep by rememberSaveable { mutableIntStateOf(0) }
    var lastWarnStep by rememberSaveable { mutableIntStateOf(-1) }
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
    val current = if (running) (start + step) % n else -1
    val next = if (running) (current + 1) % n else start
    val inCycle = elapsed % cycleMs
    val remaining = cycleMs - inCycle
    val warn = running && cycleMs > WARN_BEFORE_MS * 2 && remaining <= WARN_BEFORE_MS

    // 切替時の音（画面回転などで二重に鳴らないよう、最後に鳴らしたステップを記録）
    LaunchedEffect(step, running) {
        if (running && step > lastBeepStep) {
            lastBeepStep = step
            playBeeps(pitch, beeps, 250, 120, volume)
            vibrate(ctx, vibeIdx, beeps)
        }
    }
    // 切替10秒前の予告音（短く1回）
    LaunchedEffect(warn, step) {
        if (warn && lastWarnStep != step) {
            lastWarnStep = step
            playBeeps(pitch, 1, 150, 0, volume)
            vibrate(ctx, vibeIdx, 1)
        }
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
                            valves[if (running) current else start],
                            color = if (running) ColRed else ColSub,
                            fontSize = 88.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 92.sp,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("次のバルブ", color = ColSub, fontSize = 14.sp)
                        Text(
                            valves[next],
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
                valves.indices.chunked(cols).forEach { rowIdx ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowIdx.forEach { i ->
                            val st = when {
                                i == current -> 2
                                i == next -> 1
                                else -> 0
                            }
                            ValveDot(valves[i], st, if (cols >= 7) 13 else 15, Modifier.weight(1f))
                        }
                        repeat(cols - rowIdx.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Legend(ColRed, "開ける")
                    Legend(ColAmber, "次")
                    Legend(ColOff, "その他")
                }
            }
        }

        // ---- 設定（停止中のみ表示。画面が小さい場合はスクロール） ----
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!running) {
                Card(colors = CardDefaults.cardColors(containerColor = ColCard), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("設定（変更は自動保存されます）", color = ColSub, fontSize = 13.sp)

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Labeled("開始バルブ", Modifier.weight(1f)) {
                                Picker(valves[start], valves.indices.toList(), { valves[it] }) { startIndex = it }
                            }
                            Labeled("サイクル", Modifier.weight(1f)) {
                                Picker("$cycleMin 分", (1..60).toList(), { "$it 分" }) { cycleMin = it }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Labeled("行数", Modifier.weight(1f)) {
                                Picker("$rows 行", (1..ROW_PREFIX.size).toList(), { "$it 行" }) { rows = it }
                            }
                            Labeled("列数", Modifier.weight(1f)) {
                                Picker("$cols 列", (1..MAX_COLS).toList(), { "$it 列" }) { cols = it }
                            }
                        }
                        Text(
                            "バルブ数: ${n}個（" +
                                    ROW_PREFIX.take(rows).joinToString("、") { "${it}1〜${it}$cols" } + "）",
                            color = ColSub, fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Labeled("音の高さ", Modifier.weight(1f)) {
                                Picker(pitchLabel(pitch), PITCHES, { pitchLabel(it) }) { pitch = it }
                            }
                            Labeled("切替時の回数", Modifier.weight(1f)) {
                                Picker("$beeps 回", (1..5).toList(), { "$it 回" }) { beeps = it }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Labeled("音量", Modifier.weight(1f)) {
                                Picker(
                                    VOLUME_LABELS[volumeIdx],
                                    VOLUMES.indices.toList(),
                                    { VOLUME_LABELS[it] },
                                ) { volumeIdx = it }
                            }
                            Labeled("バイブレーション", Modifier.weight(1f)) {
                                Picker(
                                    VIBE_LABELS[vibeIdx],
                                    VIBE_LABELS.indices.toList(),
                                    { VIBE_LABELS[it] },
                                ) { vibeIdx = it }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                playBeeps(pitch, beeps, 250, 120, volume)
                                vibrate(ctx, vibeIdx, beeps)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("♪ テスト（音とバイブ）", fontSize = 18.sp, maxLines = 1) }
                        Text(
                            "音量は端末のアラーム音量に対する割合です。端末側のアラーム音量も上げてください。",
                            color = ColSub, fontSize = 12.sp,
                        )
                    }
                }
            }
        }

        // ---- 開始/停止 ----
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    lastBeepStep = 0
                    lastWarnStep = -1
                    startedAt = SystemClock.elapsedRealtime()
                    now = startedAt
                },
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
private fun ValveDot(label: String, state: Int, textSp: Int, modifier: Modifier = Modifier) {
    val bg = if (state == 2) ColRed else ColOff
    var m = modifier.aspectRatio(1f).clip(CircleShape).background(bg)
    if (state == 1) m = m.border(BorderStroke(4.dp, ColAmber), CircleShape)
    if (state == 2) m = m.border(BorderStroke(3.dp, Color.White), CircleShape)
    Box(m, contentAlignment = Alignment.Center) {
        Text(
            label,
            color = if (state == 0) ColSub else Color.White,
            fontSize = textSp.sp,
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
private fun Labeled(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier) {
        Text(label, color = ColSub, fontSize = 12.sp)
        content()
    }
}

@Composable
private fun <T> Picker(
    label: String,
    items: List<T>,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label ▼", fontSize = 18.sp, maxLines = 1)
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