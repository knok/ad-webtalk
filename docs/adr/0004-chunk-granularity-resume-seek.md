# チャンク粒度 4000→500 字（再開/seek の単位として）

読み上げテキストのチャンク上限 `Chunker.MAX_CHUNK_CHARS` を **4000 → 500 字**（文パッキング）にする。目的は TTS エンジン制限への対応ではなく、**一時停止からの再開と slider seek の粒度**を文頭レベルに下げること。

## 背景

v1 の 4000 字上限では通常記事が**チャンク 1 個**になり、再開位置（`resumeIndex`）が常に 0 のままだった。結果として「一時停止 → 再生」＝**最初から再生**になっていた（grilling 2026-12 要望①）。チャンク境界再開の仕組み（`resumeIndex`/`endedSinceResume`）自体は v1 から存在し、粒度だけが粗かった。

## Considered Options

- **文パッキング 500 字（採用）**: 文境界で貪欲に詰め、単文が超える場合のみ強制分割。再開＝文頭、slider の seek 単位も文粒度。TTS エンジン制限（speak 1 回 ~4000 字） 대비 8 倍の余裕。trade-off: チャンク数増 → 発話間の隙金がわずかに増える（Google TTS のキューは連続文を自然に扱う）。
- 4000 字据え置き＋チャンク内オフセット推定: framework TextToSpeech に**発話内位置 API が無い**（UtteranceProgressListener は utterance 単位のみ）→ 不可。
- 300 字（より細かい）: 再開粒度は上がるが発話間隙間とキューオーバーヘッドが増える。500 で文の塊として自然なため据え置き。
- 800 字（隙間最少）: 再開粒度が粗くなる（800 字分の巻き戻し）。slider の粒度との Trade-off で 500 が適。

## Consequences

- `PlayerState` に `position`（現チャンク index）/`totalChunks` が追加され、UI は SeekBar（chunk index マップ）で進行表示＋seek できる。
- `seek(index)`: PLAYING 中なら stop → 即そのチャンクから再開、PAUSED 中なら位置のみ更新（`PlayerController.seek`）。
- `TextToSpeechEngine.onUtteranceStart` が追加され、チャンク開始時に `currentChunk` を更新（position の単一情報源は service）。
- `onUtteranceEnd` に **speakAttempt 不一致ガード**が入る: stop()/seek() 後の旧 attempt の遅延コールバックを無視する（pause→play 競合と seek 後の `endedSinceResume` ずれ防止）。
- チャンク境界は文頭になるため、再開時の巻き戻し最大は 1 文（〜数十字）。