# Retained button identification

Op 12 asks which simple button owns one CSS coordinate in an already painted document. It returns an untrusted element ID. No action, event handler, navigation, HTML reparse, script engine, URL or form value is involved.

## Contract

Send the same nine unsigned 64-bit header fields used by the retained transport.

```text
[1, 12, generation, querySequence, viewportX, viewportY, displayedPaintSequence, actualPaintScroll, 0]
```

The query sequence must increase. Field 6 is the full sequence number of the PAINT reply that supplied the displayed pixels, including values above 2³². Use the clamped scroll from that reply. Do not substitute the worker's newest sequence or the latest requested position. Coordinates start at zero and address CSS pixel centers. Link op 6 keeps its own header and result type.

| Status | Meaning |
|---|---|
| 1–64 | Exact ASCII DOM ID, with four zero metadata integers. The first character matches `[A-Za-z_]`, the rest match `[A-Za-z0-9_-]`. |
| 0 | Miss, unsupported geometry, no painted frame, or a different frame sequence or scroll. |
| −1 | Malformed request, zero frame sequence, invalid dimensions, coordinates or scroll. |
| −2 | Stale generation or non-increasing query sequence. |

Nonpositive replies have no payload or metadata. Opening a new document starts without a frame. A newer paint invalidates the previous token even at the same scroll. Successful image insertion and text update clear the frame token before repaint. Close and reset drop the document. Direct callers of Session.paint may omit the new final argument. Such unsequenced paints never authorize a button query.

The service and UI must bind a request to the same worker connection, document, visible frame and gesture on both dispatch and reply. A stale response is a miss. Multiple stitched tiles or outstanding replacement frames require deferral when exact ownership is unknown. The protocol cannot detect an intentionally substituted newer frame token. No caller should map an ID directly to executable code.

## Conservative scope

Require a single principal block for an HTML button with explicit button type, a unique canonical ID, one plain text child, supported ancestors and a fully visible rectangle. Reject ancillary button attributes beyond id, type, class and style. Reject duplicate attributes, ambiguous ownership, disabled or inert controls, hidden or transparent content, offscreen or clipped targets, missing label glyphs, zero contrast against a solid background and unsupported ancestors. Require an alphanumeric Unicode code point in the decoded label, fully contained runs at least 8 CSS px in size and no run over 512 bytes. Whitespace and icon-only labels are unsupported. There is no accessibility contrast guarantee.

The check tests overlap across the whole button against unrelated boxes and fragments. It declines positioned, transformed, pinned, pseudo, shadowed, outlined or multi-column contexts, rounded buttons and non-solid backgrounds. This intentionally yields some misses on unrelated complex content. It limits the scan to 512 boxes, 2,048 lines and 4,096 fragments. The geometry check cannot evaluate every glyph's ink overhang or every unsupported CSS effect. It must remain an identification query. It does not establish authorization to perform a consequential action.

## Host checks

From the source root, use a pair of Linux session libraries. The first is the 0.9.0 baseline. The second contains op 12.

```sh
bash qa/button/check.sh "$OLD_SO" "$NEW_SO"
python3 -B qa/button/native.py "$NEW_SO"
```

The control library rejects the unknown command. Both builds must return matching full-frame hashes and metadata before and after each set of queries. The suite covers qa/device/page.html at DPR 1, 2.75 and 3, a scrolled variant, low-32-bit truncation, stale gestures across same-scroll redraw and mutation, a button moved by relayout, malformed inputs, hidden controls, overlapping geometry, explicit type and separate link replies.

To check direct source compatibility in a disposable copy, put direct.blood at render/pkg/reader_session/direct_tests.blood beside the staged session sources. From render run `blood --frozen test reader_session -k "old and frame-bound" --engine vm`.
