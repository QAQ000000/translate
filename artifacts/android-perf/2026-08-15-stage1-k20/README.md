# Stage 1 Marian device validation

Date: 2026-08-15
Device: Redmi K20 Pro Premium Edition (`raphael`)
Android: 11
Target: `192.168.6.170:40575`
Build: debug, version `0.3.19` (`versionCode 34`)
Generation budget: 96 tokens

Only translation output timing was measured. CPU percentage, temperature and RAM were not
sampled. Each row is one warm engine run after a separate model load. A Bilibili video remained
in the foreground during the runs, matching the intended playback workload. The retained rows are
single-run acceptance evidence, not a statistically stable laboratory benchmark.

| Model/corpus | Samples | Load ms | Mean first token ms | P50 total ms | P95 total ms | Decoder token/s | Cap hits |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| OPUS-MT-en-zh, fixed dialogue | 8 | 2512 | 84 | 589 | 866 | 13.49 | 0 |
| OPUS-MT-ja-zh, fixed dialogue | 8 | 2642 | 19 | 198 | 240 | 67.72 | 0 |
| OPUS-MT-ko-zh, fixed dialogue | 8 | 2653 | 24 | 233 | 347 | 59.29 | 0 |
| OPUS-MT-ja-zh, anime fragments | 14 | 3022 | 32 | 205 | 571 | 53.43 | 0 |
| OPUS-MT-ja-zh, 43-45 character long clauses | 3 | 2788 | 28 | 453 | 469 | 74.36 | 0 |

## Result

- No run reached the 96-token cap or returned a truncated result.
- The 43-45 character Japanese clauses completed in under 500 ms at P95 after model load.
- Model load remains a one-time 2.5-3.0 second cost and should not be repeated per subtitle.
- English decoding was materially slower than Japanese and Korean on this model/device set.
- The anime-fragment corpus exposed translation quality errors on very short or context-poor
  clauses. This is a model/context quality limitation, not a generation-cap or throughput failure.

Raw instrumentation output is stored beside this report.
