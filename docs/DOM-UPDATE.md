# Typed updates to retained text

The Blood renderer accepts a bounded change to an existing text container. The caller supplies the target ID, optional class token and complete replacement text. No code from the page runs in this operation. The device fixture includes a script, but the Linux test submits explicit updates and does not execute that script, dispatch clicks, run promises or navigate.

## Command contract

Operation 11 uses nine header words `[1,11,generation,sequence,idLen,classLen,0,0,totalLen]`. The byte payload is the exact concatenation of ID, class and replacement text with no delimiter. All lengths are byte counts. The final text length is totalLen minus the two token lengths.

| Field | Rules |
|---|---|
| ID | 1–64 ASCII bytes from letters, digits, underscore or hyphen. Exact case-sensitive unique match in the current document. |
| Class | Empty means leave classes alone. Otherwise one token, same alphabet and length bound. Existing classes remain. Repeated tokens are not appended. Adding a token requires room for the old class value, a space and the token within 512 bytes. |
| Text | 0–2048 well-formed UTF-8 bytes. Empty removes the text. ASCII control bytes other than tab, LF and CR are refused. Literal angle brackets and ampersands stay text. |
| Total | 1–2176 bytes, within the existing bounded command buffer. |

Every reply uses zero metadata fields and zero output bytes. Status 0 indicates success, −1 an invalid command or unsupported operation, −2 a stale generation, and −4 a rejected layout. A success keeps the active generation and updates its page height. The caller should invalidate cached frames and request a fresh paint using the prior scroll position. The paint reply reports the new document height and clamped scroll offset.

## Scope and failure behavior

Only HTML div, span and p under body with zero children or one text child are supported. Nested markup, foreign ancestors, form and link contexts, event attributes and editable controls are excluded. The HTML tokenizer records duplicate ID or class attributes before dropping later occurrences. Such ambiguity anywhere in the document disables this operation. The DOM is inspected for duplicate ID values across connected elements. A page with a pending image selection or a registered bitmap is excluded so the update cannot misdirect resource delivery or lose natural sizing.

Text and class updates use the engine's DOM setters. The implementation recomputes all styles and layout from the retained DOM at the existing viewport size. It rebuilds font and paint caches on success. It retains the old render state until layout passes the existing box and height limits. If layout is rejected the original text and class are restored and the old presentation remains active. This rollback covers ordinary checked failures. A process trap still requires normal renderer recovery. Reflow attempts, including rejected layouts, are limited to 32 per document to bound work and retained arena growth. OPEN starts a fresh budget. The implementation makes no incremental reflow or frame-rate claim.

## Reproduction

After building a matching Linux session library, run

```sh
python3 qa/dom/update.py /path/to/libbloodsession.so qa/device/page.html
```

The fixture uses the ID panel, class expanded and text Updated · पुणे. The test compares complete RGBA and metadata with separately opened static reference HTML for intermediate and final states at three device pixel ratios, samples the colored panel and checks height and scroll after relayout. It also checks stale generations, invalid encoding and lengths, unsupported and ambiguous elements, literal text, class preservation, empty targets, rejected layout rollback and the per-document update budget.

For the prior static reference run, supply the unmodified 0.8.8 Linux host library and add `--references` after the HTML path. The reference run opens the three states separately and never issues operation 11.

## Staged host results

With Blood 0.0.25 the update suite recorded 251 commands, 37 opens, 52 successful updates, 98 rejected updates and 58 paints. The complete frame hashes of Ready, Queued and Updated agreed with the separate 0.8.8 static run at DPR 1, 2.75 and 3. At 393 CSS pixels wide, the colored panel measured 48 → 112, 132 → 308 and 144 → 336 output pixels respectively. At a 120 CSS pixel viewport height the page grew from 224 to 288 CSS pixels. The deliberately over-height class returned −4 and the previous frame remained identical.

The separate 165-frame regression workload matched all reference frames but recorded severe timing outliers. Its mixed Linux paint-through-copy wall time was 4.42 / 32.78 / 1362.91 ms at p50 / p95 / p99. This shared-host correctness run does not measure operation 11 latency, Android display timing or a release-to-release speed change.
