# D1 / 3.9 device validation (partial)

Date: 2026-09-11
Device: Redmi K20 Pro Premium Edition (`raphael`), Android 11 / API 30, adb over Wi-Fi
Target build: release, `app.lingualive.caption` 0.3.22 (37), signed with the local
`lingualive-release.jks` (cert SHA-256 `49AA0F31B4CD3B11...A94FDAC6`, matching
`~/.android/lingualive-release-signing.txt`)
Config: internal audio (AudioRecord `inputSource 8`, i.e. REMOTE_SUBMIX) · Japanese → Simplified
Chinese · ReazonSpeech Zipformer INT8 · OPUS-MT ja→zh · translation on

## Install and data preservation

- Local signed release APK built from the D1 working tree; `adb install -r` reported `Success`.
- Installed package stayed 0.3.22 (37); the previously installed build was a release build
  (no `DEBUGGABLE` flag), so the same-key replacement kept app data.
- Model storage was byte-identical before and after the replacement install:
  `du -s` = 1081788 KiB total, unchanged in both readings.

## Real-audio pipeline (functional evidence)

Source audio: 60 s NHK Japanese news excerpt, looped to 10 minutes with `ffmpeg`, played by
an on-device media player (`state:started`, `usage=USAGE_UNKNOWN`) so playback capture could pick
it up.

| Session | ASR partial events | ASR final/endpoint events | sequence range | VAD probability |
| --- | ---: | ---: | --- | --- |
| 23:32:33 (pid 24987) | 121 | 29 | 1–99 | 0.0253 – 1.0000 |
| 23:36:29 (pid 28129) | 218 | 42 | 1–260 | 0.0123 – 1.0000 |

Silence-only session for comparison (23:26:47, no playback yet): VAD 0.0011 – 0.0027.

Translation chain for the longer session:

| Metric | Value |
| --- | ---: |
| `event=request` | 95 |
| Marian runs (`total_ms=`) | 95 |
| `event=result` | 95 |
| `event=applied` | 95 |
| `dispatch kind=draft` | 58 |
| `discard kind=` (draft superseded by stable) | 1 |
| `E`-level LinguaLive lines / exceptions | 0 / 0 |

So with the D1 coalescing path in place, every submitted translation completed and applied, no
stable content was dropped or duplicated, and the only discard was the intended
"draft superseded by a stable" case.

Sample chain from the same session (text is from the logs, kept verbatim):

```text
session=1 segment=7 sequence=42 state=partial draft_translation_ready=true  text="こ"
session=1 segment=7 sequence=43 state=partial draft_translation_ready=false text="こした"
session=1 segment=7 sequence=44 state=partial draft_translation_ready=false text="こしたこの"
request_id=13 event=result  source="この建物をはじめ県庁全体で千八百人の方が身を寄せたということです"
                            translation="也就是说,从该建筑物开始,整个县厅有1000人参与。"
request_id=13 event=applied stable=false superseded=false
```

## Why the install path wedged (root diagnosis)

After the first replacement install succeeded, every later `adb install` / `pm install` /
`cmd package install` blocked with no output. Root diagnostics show this is **not** a
PackageManager deadlock but a kernel/VFS stall on the userdata partition
(`/data`, ext4 on `/dev/block/sda31`):

```text
PID     STAT  WCHAN         CMD
14447   D     lookup_slow   com.android.settings          <- unrelated app, also stuck
14740   D     iterate_dir   sh -c "ls -ld /data/app/vmdl*.tmp ..."
14791   D     iterate_dir   sh /data/local/tmp/lg-diag.sh
14840   D     iterate_dir   ls /data/app
14847   D     lookup_slow   ls -l /data/app/vmdl615893122.tmp
13188   D     path_openat   apd uid-listener
83      D     down          [iomonitor]
```

Kernel stacks: `iterate_dir -> SyS_getdents64` and
`lookup_slow -> walk_component -> path_lookupat -> SyS_faccessat` — every stuck task sits in
directory iteration or dentry lookup, i.e. below the framework.

Kernel log:

```text
[   85.840160] fec_decode_bufs: 4 callbacks suppressed      <- UFS block-layer FEC decode
[  506.431647] ext4_readdir+0x254/0x80c                     <- same function the tasks are stuck in
[    4.759622] EXT4-fs (sda31): 29 orphan inodes deleted
[    4.759629] EXT4-fs (sda31): recovery complete
```

Also present: a custom kernel hook spamming 2337 `[NoHello::session] DROP mm=... found=0` lines,
which is a plausible contributing factor on this Magisk + custom-kernel device.

Two orphaned install sessions were left sealed-but-uncommitted in
`/data/system/install_sessions.xml` (`615893122`, `1772397087`, both `sizeBytes=70041323`,
staging dirs `/data/app/vmdl*.tmp`). Many root/shell commands that touch `/data/app`
(`ls /data/app`, `pm path`, `pm list packages` in some forms) hang in uninterruptible sleep, while
unrelated paths (`du /sdcard/...`, `cat /data/system/install_sessions.xml`, `dumpsys`) still work.

Conclusion: the install hang is a symptom. `D`-state tasks cannot be killed and session cleanup
(`pm install-abandon`) cannot recover them — a reboot is required, after which ext4 journal replay
and framework cleanup remove the staged sessions. If installs keep wedging afterwards, the storage
layer and the custom kernel are the prime suspects, not the app.

## D1 coalescing counters (instrumented build)

After the device reboot the instrumented build installed cleanly (`adb install -r`, 24 s,
sha256 `f42f2f367d24264c9c84ddff02101ff52cab0013629a2fd1784115d61f75db31`; models unchanged at
1081788 KiB). One 60-second session of real audio produced:

```text
LinguaLive.PartialSlot: scope=interval event=summary offered=59 coalesced=0 applied=50 stale_rejected=9  pending=false drain_scheduled=false
LinguaLive.PartialSlot: scope=stop     event=summary offered=79 coalesced=0 applied=65 stale_rejected=14 pending=false drain_scheduled=false
```

Cross-checks against the same session:

| Evidence | Value | Reading |
| --- | --- | --- |
| `state=partial` ASR events | 79 | equals `offered=79` — every partial reached the slot |
| `applied + stale_rejected` | 65 + 14 = 79 | counter arithmetic is self-consistent |
| `stale_rejected` share | 14/79 = 18% | partials produced before the newest accepted stable were dropped instead of repainting over it |
| `endpoint_reason=STOP` | 4 | stop path emitted STOP endpoints |
| translation `request/result/applied` | 27 / 27 / 27 | no failures, no exceptions, no `E` lines |
| stop summary | `pending=false drain_scheduled=false` | slot and drain runnable both clean at shutdown |
| `ps -A \| grep lingualive` after stop | 1 process | main process only; the `:caption` process exited |

Graceful-stop tail flush, read from the end of the same session log:

```text
LinguaLive.Recognize:      segment=14 kind=final endpoint=true endpoint_reason=STOP audio_ms=802 ...
LinguaLive.ASR.Text:       session=1 segment=14 sequence=93 state=final endpoint=true endpoint_reason=STOP text="はい"
LinguaLive.ASR.Text:       event=resolved_final key=1:14:93 endpoint_reason=STOP text="はい"
LinguaLive.Schedule:       dispatch kind=stable queue_ms=4 chars=17
LinguaLive.Translation.Text: request_id=27 event=request source="千葉市中央区にある千葉県庁ですはい"
LinguaLive.PartialSlot:    scope=stop event=summary offered=79 ...
LinguaLive.Translation.Text: request_id=27 event=result translation="位于千叶市中央区的千叶县厅"
LinguaLive.Translation.Text: request_id=27 event=applied stable=true superseded=false
```

So the tail clause reached the stable path, was translated, and was committed as a stable translation
before the service shut down.

`coalesced=0` is expected at this event rate: ReazonSpeech produced ~1.3 partials/s, far below one
per 32 ms drain window, so nothing had to be merged. The merge path only matters for bursts (fast
online models or a stalled main thread). A control session recorded while nothing was playing
produced `offered=0`, which is the expected "no activity, no counters" result and shows the
instrumentation does not fabricate activity.

## Screenshots of the overlay

`screenshots/06-overlay-running.png` shows the overlay with real content while the app is in the
background:

```text
原文  …んですけども今親御さんが迎えに来てい
译文  我刚从大学回来,但是现在我爸来接你了
```

## What is not validated yet

1. **Main-thread block scenario** ("block the main thread for 500 ms, then only the newest partial
   renders"). Not reproducible from adb alone; it needs either an artificial stall in a test build
   or the Perfetto slice count.
2. **Perfetto comparison for D2.** `atrace` on this MIUI build produced no application trace
   sections at all across three attempts (including one with the `:caption` process started while
   tracing was active), so the `LinguaLive#partialDrain` slice count and any jank claim cannot be
   evidenced on this device.
3. **Merge-path exercise**: no run yet produced `coalesced > 0`; see above for why.

## Files

- `logs/` — diagnostic logs pulled from the device for every session of this run, including the
  empty sessions that only captured silence and the two real-audio sessions above.
- `device-logcat-filtered.txt` — device logcat filtered to LinguaLive, package, AudioRecord and
  MediaProjection lines (3413 of 207611 lines).
- `screenshots/` — device screenshots: overlay drawn over the system chooser, the MediaProjection
  consent dialog, playback started, the app running, and the device state when installs stopped
  responding.

## Reproduction

Test audio was generated from the repository's own NHK excerpt:

```bash
ffmpeg -y -stream_loop 9 -i artifacts/android-perf/2026-08-15-nhk-0815/nhk-0815-120s-180s.mp3 \
  -c copy work/nhk-loop-10min.mp3
adb push work/nhk-loop-10min.mp3 /sdcard/Music/lingualive-test-loop.mp3
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
  -d file:///sdcard/Music/lingualive-test-loop.mp3
adb shell am start -a android.intent.action.VIEW \
  -d file:///sdcard/Music/lingualive-test-loop.mp3 -t audio/mpeg
```

Device driving notes for this ROM (MIUI, Android 11):

- The subtitle overlay sits above system dialogs, so it swallows taps in its own bounds. Either
  lock it (`设置 → 锁定并允许点击穿透`) or keep it hidden while tapping other windows.
- `停止实时字幕` stops recognition but leaves the `:caption` process alive; only `停止并隐藏`
  ends the process. That matters when a fresh process must pick up tracing flags.
- `atrace -a app.lingualive.caption` and `-a app.lingualive.caption:caption` both produced traces
  with zero application sections, even with the process restarted while tracing was active.
- Diagnostic logs are pulled with
  `adb pull /sdcard/Download/LinguaLive/logs/ artifacts/android-perf/<run>/` (note that the
  `logs/` directory name is appended to the destination).
