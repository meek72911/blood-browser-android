# Retained image discovery and insertion

The Blood session can expose one untrusted image reference for host review. It can install one validated still PNG at that node without reparsing the page or changing layout. Neither operation performs a network request.

## Discovery

Request `[1,9,generation,sequence,0,0,0,0,0]` with an empty payload. On success the status is a byte count from 1 through 2048, the four metadata words are zero and the payload contains exactly the UTF-8 DOM src value. HTML character references have already been interpreted by the parser. There is no URL resolution, trimming, rewriting or percent decoding. Status 0 means no eligible candidate, −1 means invalid arguments, and −2 means inactive generation. All three have empty metadata and payload.

The first eligible img in retained tree order wins. Discovery remembers its node in that document. It can be repeated before insertion. A candidate must have numeric HTML width and height, each 1–5 decimal digits with a value of at least 4, plus matching fixed computed CSS pixel dimensions and matching laid-out content dimensions. CSS-only sizing, Auto, percentage sizing and generated replacements are excluded. The element needs an opaque static replaced box and must pass the existing form visibility checks. Ancestor checks reject transforms, hidden content, non-visible ancestor overflow and linked images. The box may be below the fold. These checks cover supported styles, without guaranteeing lack of occlusion.

The remaining tree is still checked after finding a candidate. Any base, picture, source, srcset or http-equiv blocks discovery. Images with data sources, alternate references, sizes, maps, cross-origin or referrer policy attributes also block discovery. The HTML tokenizer flags duplicate src, width or height attributes on any tag before normal DOM deduplication. This flag blocks discovery without modifying the DOM. Unsupported candidates can cause conservative misses even when unrelated to the desired image.

Relative paths and literal lowercase https:// with a limited ASCII authority are supported. Explicit ports, userinfo, protocol-relative references, fragments, bare queries, ASCII whitespace and controls, backslashes and unsupported schemes are refused.

## Delivery

Request `[1,10,generation,sequence,0,0,0,0,byteCount]` with 1–12,288 raw PNG bytes. A successful discovery in this generation is required. Status 0 indicates successful registration, −2 indicates an inactive generation and −1 indicates invalid arguments, an unavailable target or a rejected image. No response carries metadata or bytes. Malformed bytes leave the page and selected node intact. CLOSE, RESET and OPEN drop the selection along with the page. After success op9 returns a miss and op10 rejects further deliveries until a new document opens.

The same decoder and bounds as the inline PNG path apply. The payload must be a non-interlaced RGB8 or RGBA8 PNG with only IHDR, IDAT and IEND chunks. The limits are 64 chunks, 512 pixels per axis and 16,384 pixels total. A successful command registers a premultiplied bitmap at the selected node, clears the selection and invalidates the cached paint scene. The retained layout and glyph cache stay in place. The caller must discard stale cached frames and request PAINT again at the active scroll position.

## Caller boundary

OPEN carries no trusted origin. Positive discovery is never authorization to fetch. The host must resolve the reference against the final trusted page URL and compare the canonical scheme, host and effective port. Enforce web and application policy, including response-header CSP, outside the renderer. Require explicit approval and reject unsafe redirects and stale tab, generation or URL associations. Operation 10 accepts bytes alone. The renderer cannot verify which origin the caller obtained those bytes from.

## Linux host checks

Run both commands after a Linux retained build.

```sh
python3 qa/image-ref/native.py /path/to/libbloodsession.so
python3 qa/image-ref/insert.py /path/to/libbloodsession.so
```

The discovery suite checks byte limits, escaping, unsupported references, ambiguous markup, layout eligibility, state changes and frame preservation. The insertion suite checks malformed and stale delivery, original and replaced frames at two scroll offsets, surrounding content, a second untouched image, repeated commands, reset and document replacement. Fixtures are synthetic and offline.

## Android caller

Only a newly accepted network response can set the transient eligibility bit. The Activity excludes private, no-store, protected, query-bearing and non-HTML documents and any response chain reporting CSP or CSP-Report-Only. The eligibility bit remains attached to the exact in-memory history entry. A decoded session, replaced body or unknown provenance fails closed. The app validates the literal against an independent static HTML subset. The smaller host subset requires quoted attributes, one matching src, a restricted element list, no comments, no script, no markup inside style/title, and 1–4 digit width and height. A link with the same name cannot stand in for an image. Reject any base, http-equiv or unsupported markup.

The user sees a full LTR address in a secure dialog with obscured-touch filtering. Only explicit approval starts a request. The target is query-free, on the committed document's HTTPS origin, with only unreserved ASCII path segments. No dot segments, escapes, redirects, cookies, credentials, Referer or ambient Android HTTP cache. The tracker filter and existing public-address, peer and platform TLS checks apply. Accept only a 200 identity response with a single image/png body, explicit Content-Length, exact EOF and a PNG signature. A 15 second deadline, Stop, pause and navigation cancel the request. Recheck generation, renderer and viewport before sending bytes. Old bitmap tiles retire on successful frame replacement. A rejected response preserves the prior page. An explicitly confirmed GET can still carry a tracking identifier or have server-side effects. Do not use sensitive sites.
