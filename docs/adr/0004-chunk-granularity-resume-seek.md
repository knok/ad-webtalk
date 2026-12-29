# チャンク粒度 4000→500 字（再開/seek の単位として）

読み上げテキストのチャンク上限 `Chunker.MAX_CHUNK_CHARS` を **4000 → 500 字**（文パッキング）にする。目的は TTS エンジン制限への対応ではなく、**一時停止からの再開と slider seek の粒度**を文頭レベルに下げること。

## 背景

v1 の 4000 字上限では通常記事が**チャンク 1 個**になり、再開位置（`resumeIndex`）が常に 0 のままだった。結果として「一時停止 → 再生」＝**最初から再生**になっていた（grilling 2026-12 要望①）。チャンク境界再開の仕組み（`resumeIndex`/`endedSinceResume`）自体は v1 から存在し、粒度だけが粗かった。

## Considered Options

- **文パッキング 500 字（採用）**: 文境界で貪欲に詰め、単文が超える場合のみ強制分割。再開＝文頭、slider の seek 単位も文粒度。TTS エンジン制限（speak 1 回 ~4000 字）の 8 倍の余裕。trade-off: チャンク数増 → 発話間の隙金がわずかに増える（Google TTS のキューは連続文を自然に扱う）。
- 4000 字据え置き＋チャンク内オフセット推定: framework TextToSpeech に**発話内位置 API が無い**（UtteranceProgressListener は utterance 単位のみ）→ 不可。
- 300 字（より細かい）: 再開粒度は上がるが発話間隙間とキューオーバーヘッドが増える。500 で文の塊として自然なため据え置き。
- 800 字（隙間最少）: 再開粒度が粗くなる（800 字分の巻き戻し）。slider の粒度との Trade-off で 500 が適。

## Consequences

- `PlayerState` に `position`（現チャンク index）/`totalChunks` が追加され、UI は SeekBar（chunk index マップ）で進行表示＋seek できる。
- `seek(index)`: PLAYING 中なら stop → 即そのチャンクから再開、PAUSED 中なら位置のみ更新（`PlayerController.seek`）。
- `TextToSpeechEngine.onUtteranceStart` が追加され、チャンク開始時に `currentChunk` を更新（position の単一情報源は service）。
- `onUtteranceEnd` に **speakAttempt 不一致ガード**が入る: stop()/seek() 後の旧 attempt の遅延コールバックを無視する（pause→play 競合と seek 後の `endedSinceResume` ずれ防止）。
- チャンク境界は文頭になるため、再開時の巻き戻し最大は 1 文（〜数十字）。

## 追記 2026-12（実機検証: 文 1 チャンク化）

実機検証（Pixel 9 Pro Fold）で、500 字パッキングが本 ADR が言う「文頭粒度の再開」を
実現しきれていなかったことが判明した:

- **pack 境界 ≠ 文頭**: 文を 500 字まで貪欲に詰めるため、再開位置は pack 境界になる。
  1 チャンク ≈ 85 秒（500 字 ÷ 5.9 字/秒）で、**チャンク途中どこで止めても最大 85 秒巻き戻し**。
  特に chunk 0 途中での pause = 再開 = chunk 0 = 実質「最初から再生」で、grilling 要望①が
  半分しか解決していなかった。
- **短いページ = 1 チャンク**: 116 字のページは 1 チャンク止まり → `seekBar.max=0` →
  **slider が動かない**（表示のみ）。

エミュレータ E2E が PASS したのは「chunk 0 完了後に pause」→ `resumeIndex=1` →
chunk 1 から正しく再開したから。**実機は chunk 0 途中で pause** — 経路の差異ではなく
タイミングの差異だった。

### 決定: 文 1 つ = チャンク 1 つ（パッキング廃止）

`Chunker.chunk()` を**文 1 つ = チャンク 1 つ**に変更（500 字超の超長文のみ
hardSplit）。`MAX_CHUNK_CHARS=500` は hardSplit 上限（TTS エンジン制限）として維持。

| | 500 字パッキング（旧） | 文 1 チャンク（新） |
|---|---|---|
| 再開ドリフト | ≤85 秒（pack 境界） | **≤1 文（〜5-14 秒）** |
| 1353 字の chunk 数 | 3 | 161 |
| slider（116 字ページ） | max=0 動かない | 2-3 chunk・機能 |

Consequences の「再開時の巻き戻し最大は 1 文」を**ようやく実現**する（パッキングが
破っていた）。空白のみのセグメントはラウンドトリップ維持のため個別チャンクとなる
（TTS は即時スキップするため実音への影響なし）。

### 実機検証

- 1353 字 → **161 チャンク**
- **pause→resume**: `pos=23` で pause → `読み上げ開始: 138 チャンク（23 から）` →
  **chunk 23 から再開**（ドリフト 0 chunk）
- **slider seek**: 中央 tap → `chunk 80`（161 の中央）→ `pos=80/161`
- ChunkerTest 8/8（`eachSentenceIsItsOwnChunk` / `longTextSplitsIntoSentences` を追加）