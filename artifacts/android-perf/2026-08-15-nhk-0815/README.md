# NHK 0815 one-minute ASR and translation validation

Date: 2026-08-15

- Device: Redmi K20 Pro Premium Edition (`raphael`), Android 11
- App: debug `0.3.19` (`versionCode 34`)
- Source: `C:\Users\hssqz\AppData\Local\CapCut\Videos\0815.MP3`
- Test interval: `02:00-03:00`
- Input: 16 kHz, mono, signed 16-bit little-endian PCM
- CPU mask: `0x70` (three selected cores)
- Scope: output latency, ASR coverage, segmentation, translation token rate, and text quality
- Excluded: temperature, RAM, and whole-device CPU sampling

The one-minute interval contains continuous NHK news speech with ordinary short pauses. The
fixed-window probes consume the PCM as fast as possible; their RTF values measure inference
headroom, while the window duration represents how much speech must be available before that
hypothesis can be produced.

## ASR results

| Engine / window | Cold load | Inference RTF | Window P50 | Window P95 | Result |
| --- | ---: | ---: | ---: | ---: | --- |
| Streaming Zipformer multilingual, online | 8,020 ms | 0.358 | chunk 0 ms | chunk 135 ms | 16 endpoints, only 5 non-empty |
| SenseVoice, 1 s | about 6.2 s | 0.099 | 96 ms | 109 ms | Fast but highly fragmented |
| SenseVoice, 4 s | about 6.2 s | 0.071 | 275 ms | 404 ms | Usable corrections, several word errors |
| SenseVoice, 10 s | 6,155 ms | 0.068 | 644 ms | 849 ms | Complete coverage, moderate word errors |
| ReazonSpeech, 1 s | 6,228 ms | 0.139 | 142 ms | 178 ms | Fast but highly fragmented |
| ReazonSpeech, 2 s | 5,933 ms | 0.105 | 212 ms | 242 ms | Still dominated by half-sentence fragments |
| ReazonSpeech, 3 s | 6,046 ms | 0.094 | 281 ms | 308 ms | Better context, but frequent boundary truncation remains |
| ReazonSpeech, 4 s | 5,640 ms | 0.075 | 290 ms | 350 ms | Best practical Japanese corrections |
| ReazonSpeech, 10 s | 6,054 ms | 0.066 | 641 ms | 764 ms | Best Japanese coverage and wording |

The online multilingual model produced its first partial after 2.1 seconds of audio and processed
the minute in 21.5 seconds. It committed only these five non-empty endpoints:

1. `千葉市中央区にある千葉県庁です`
2. `滞在施設としてオープンしました`
3. `毛布も配られました`
4. `ということでした`
5. `ところにある木更津まで帰るんですけれど今親御さんが迎えに来ているということです`

Eleven other endpoints were empty. SenseVoice and ReazonSpeech both found continuous speech in
the same ranges, so the missing content is an online-model coverage problem on this recording,
not silence or insufficient device throughput.

ReazonSpeech was initially invoked through the online benchmark and exited because that route
requires online-Zipformer metadata such as `encoder_dims`. This was a benchmark mismatch. The
production factory correctly routes ReazonSpeech's `transducer` format through
`ReazonSpeechEngine`; all fixed-window ReazonSpeech runs through that production path succeeded.

Representative 4-second comparison:

| Interval | SenseVoice | ReazonSpeech |
| --- | --- | --- |
| 00-04 s | `千葉市中央区にある千葉県庁です` | `千葉市中央区にある千葉県庁です` |
| 12-16 s | `引体で千八百人の方が見寄世だということですこの` | `この全体で千八百人の方が身を寄せたということです` |
| 36-40 s | `えここで一位を沸かしたという男子大学生にお話を聞きました富山から` | `ここで一夜を明かしたという男子大学生にお話を聞きました` |
| 52-56 s | `ちみに三十五キロほど行ったところにある気津まで帰るんですけども今` | `南に三十五kmほど行ったところにある木更津まで帰るんですけど` |

ReazonSpeech is the stronger local Japanese ASR choice for this news sample. Both models have
ample inference headroom on the device.

The 2-second and 3-second follow-up runs do not justify changing the production correction window.
The 2-second output repeatedly ended at fragments such as `千葉市中央`, `千八百人の方が面`,
`アルミ`, and `この一`. The 3-second output was more informative but still ended at
`オープンし`, `というこ`, `アルミ製の保温の下`, and `迎えに`. A 3-second correction could
save roughly one second before the first draft, but it does not reliably provide a translation-ready
clause. The current 4-second correction remains the conservative default; a 3-second mode should
only be reconsidered with overlapping-window and end-to-end subtitle quality evidence.

## Translation results

All translation runs used `OPUS-MT-ja-zh`, a 96-token generation budget, and no cap hit.

| Input | Samples | Load | P50 | P95 | Decoder token/s | Quality observation |
| --- | ---: | ---: | ---: | ---: | ---: | --- |
| Five online-ASR endpoints | 5 | 1,852 ms | 126 ms | 266 ms | 107.84 | Short fragment became Cantonese |
| SenseVoice raw 10 s windows | 6 | 1,882 ms | 378 ms | 458 ms | 116.79 | One full window became Cantonese; semantic drift |
| SenseVoice sentence boundaries | 10 | 1,764 ms | 190 ms | 375 ms | 112.76 | No Cantonese, but ASR errors remained |
| ReazonSpeech raw 10 s windows | 6 | 1,603 ms | 265 ms | 448 ms | 108.03 | No Cantonese; number and role errors |
| ReazonSpeech sentence boundaries | 8 | 1,443 ms | 146 ms | 294 ms | 118.45 | Best run, but still below reliable news quality |

The short source `ということでした` translated as `佢哋嘅精神`. One unpunctuated SenseVoice
window also became a Cantonese sentence. Sentence boundaries removed Cantonese from both
controlled runs, showing that fragment shape is a major trigger, but Marian still made material
errors on clean ReazonSpeech text:

- `千八百人` became `1000人`.
- `身を寄せた方たち` lost its intended meaning.
- `木更津まで帰る` acquired incorrect person or tense.
- `保温のシート` became `保温座椅`.

This is model quality, not token speed or output truncation.

## Pipeline conclusion

The device is not the limiting factor. A realistic local final-subtitle budget with ReazonSpeech
is roughly 500 ms endpoint silence + 300-700 ms final ASR + 150-300 ms Marian translation, or
about 0.95-1.5 seconds after speech ends when queues are clear. Translation generation itself is
comfortably below 0.5 seconds for these clauses.

The highest-impact remaining issue is hypothesis policy:

1. One-second ASR windows return local fragments such as `千葉市`, `千葉県`, and `園長です`.
2. The app submits sliding one-second partials every 600 ms and permits Marian draft translation.
3. Those fragments are not semantically complete and can produce churn, incorrect Chinese, or
   Cantonese-looking output before the 4-second correction or endpoint arrives.
4. Stable local translation is only committed at an endpoint; final quality therefore arrives
   later even though both models are fast enough.

The next minimal improvement should keep 1-second ASR for responsive source text but stop treating
every one-second fragment as translation-ready. For Japanese local translation, submit drafts only
after a 4-second correction, a semantic boundary, or a minimum stable text threshold; preserve the
previous translation while a shorter fragment is still mutable. Prefer ReazonSpeech when the input
language is explicitly Japanese. Do not spend the next iteration tuning token generation speed.

## Implemented draft gate and device validation

The minimal hypothesis policy is now implemented without adding another sentence-boundary model:

- Offline 1-second partials continue to update source subtitles but set
  `draft_translation_ready=false`.
- Offline 4-second `finalCorrection` events set `draft_translation_ready=true` and may replace the
  translation draft.
- Online Zipformer cumulative partials remain draft-capable because they retain segment context.
- An endpoint display event updates source text only. It no longer submits a redundant draft before
  the stable endpoint translation.

On the Redmi K20 Pro during concurrent media playback, detailed logs confirmed that ordinary
offline partials did not produce `dispatch kind=draft`. One observed 6.8-second segment produced
one draft at the 4-second correction and one stable request at the endpoint, with no second endpoint
draft. Its measured timings were approximately 1,499 ms for the 4-second correction ASR, 2,784 ms
for endpoint ASR, and 272 ms for Bergamot translation. This makes ASR long-window inference and
the correction policy the dominant first-translation latency; translation token generation is not
the current bottleneck.

## Artifacts

- `nhk-0815-120s-180s.mp3`: listenable one-minute excerpt
- `nhk-0815-120s-180s.pcm`: device benchmark input
- `nhk-multilingual-120s-180s.json`: online multilingual Zipformer report
- `nhk-sensevoice-1s.json`, `nhk-sensevoice-4s.json`, `nhk-sensevoice-120s-180s.json`
- `nhk-reazon-1s.json`, `nhk-reazon-2s.json`, `nhk-reazon-3s.json`,
  `nhk-reazon-4s.json`, `nhk-reazon-10s.json`
- TSV files: exact ASR outputs and sentence-boundary comparison corpora

`OfflineAsrBenchmarkProbe` is test-only and is excluded from the production APK.
