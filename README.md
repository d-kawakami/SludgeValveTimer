# 汚泥引き抜きバルブ タイマー

制御コントローラを停止して点検する際に、汚泥引き抜きバルブを人力で順に開閉するための、リファレンスガイド用Androidアプリです。
画面を見ながら「いま開けるバルブ」と「次のバルブ」を確認できます。

## 画面例

<table>
  <tr>
    <td align="center"><b>開始したとき（動作中）</b></td>
    <td align="center"><b>停止したとき（待機中）</b></td>
  </tr>
  <tr>
    <td><img src="doc/home_on.jpg" alt="動作中の画面" width="300"></td>
    <td><img src="doc/home_off.jpg" alt="待機中の画面" width="300"></td>
  </tr>
</table>

## 機能

- 開始バルブから x1 → x2 → … → y7 → x1 … の順に、サイクル時間ごとに自動で切り替え
- 「いま開けるバルブ」を赤、「次のバルブ」を黄色の枠で表示
- 開時間（mm分ss秒）、残り時間、合計時間（hh時間mm分ss秒）、進行バーを表示
- 開始バルブ（x1〜y7）とサイクル（1〜60分）をドロップダウンで選択（初期値: x1 / 3分）
- 切替10秒前に予告音、切替時に長めのビープ音
- 動作中は画面を消灯しない
- 停止時は確認ダイアログを表示（誤タップ防止）

## 使い方

1. 開始バルブとサイクル（分）を選ぶ
2. 「開始」を押す
3. 赤く点灯したバルブを開け、サイクル時間が経過したら次のバルブへ
4. 終わったら「停止」（経過時間はリセットされます）

※ 動作中は開始バルブとサイクルを変更できません。

## ビルド方法

1. Android Studio で Empty Activity（Jetpack Compose）のプロジェクトを作成
2. `MainActivity.kt` を本アプリのものに置き換え（1行目の `package` はプロジェクトの名前に合わせる）
3. `app/build.gradle.kts` の `compileSdk` を 37 以上にする（依存ライブラリの要件）
4. Sync して実行

動作確認済みの設定: `minSdk = 24` / `targetSdk = 36` / `applicationId = "com.example.sludgevalvetimer"`

## バルブ構成の変更

`MainActivity.kt` 上部の設定を書き換えます。

```kotlin
private val VALVES = listOf("x1", "x2", ..., "y7")  // バルブ名の一覧
private const val COLUMNS = 7                       // 1行に並べる個数
private const val DEFAULT_CYCLE_MIN = 3             // 初期サイクル(分)
private const val WARN_BEFORE_MS = 10_000L          // 予告音のタイミング(ミリ秒)
```

バルブを12個にする場合は、`VALVES` を12個にして、`COLUMNS` を 6 にすると2段に収まります。

## 注意

- 本アプリは操作の目安を表示するタイマーです。実際の弁操作は、現場の手順書と安全確認に従ってください。
- 端末の音量（アラーム音量）が小さいと、ビープ音が聞こえない場合があります。
