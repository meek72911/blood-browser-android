# Direct review of static search forms

## Retained protocol

Query op 16 uses [1,16,activeGeneration,newSequence,viewportX,viewportY,displayedPaintSequence,paintScrollY,0]. Coordinates are integer CSS pixels from the viewport's left and top. The renderer uses the pixel center. Success returns the untrusted DOM action followed by the field name, with UTF-8 byte lengths [actionBytes,nameBytes,0,0] and exact total status in 1 through 2048. An empty action is allowed, an empty name is not. No field value, query, ID, script or navigation is returned. Miss or noncurrent displayed sequence or scroll returns 0, invalid envelope -1 and stale document or command -2. A successful operation cannot change the page, produce a paint, or issue a request.

This reuses op 8 discovery and op 12 geometry. It requires a single explicit sequence of form start, input, button start, button end and form end. A small parser observation tracks the tokens before HTML recovery to detect ignored nested form starts. It does not affect tree construction or old operations. Duplicate attributes disable the shortcut. The retained DOM must independently preserve that ownership. The input must be search, or explicit text in a role=search form. The existing exact field allowlist applies. An HTML button with a single text label may omit its type or use type=submit. Empty, bare or unsupported type values, image and input submit controls, multiple controls, overrides, hidden or disabled controls, POST and reset are excluded. The old menu may support a broader subset. A prior typed text mutation disables the shortcut until document replacement.

The button must be fully in the displayed viewport, with an unambiguous principal box, visible label and no unsupported compositing, overlap or clipping. Old direct-button ID behavior remains in op 12. This is a conservative geometry check and cannot promise text readability or support arbitrary web layouts.

## Android caller

A plain view tap tries the existing op 6 link query first. Only its ordinary zero-result miss may trigger one op 16 probe within the same isolated service request and deadline. Fragment misses and armed runtime button queries stay separate. The reply has a dedicated submit-result key, the two length fields and the original paint sequence. No action/name payload is interpreted as a link.

The shortcut reuses the conservative live network eligibility recorded in 093 as imageEligible. It requires a normal fresh HTML document with no source query, cache, CSP, no-store or private state. This bit alone is insufficient. The Activity rechecks the exact history entry, source bytes by identity, URL, renderer, frame sequence, epoch, scroll and interaction token before offering the blank editor and again through review and confirmation. It routes the untrusted action and name through SearchForm.inspect and only the newly typed value through SearchForm.submit. Existing component, same-origin, length, tracker and canonical destination checks remain. The ordinary menu remains separate. No additional network permission, silent submission or script execution is added.

## Tests

Run python3 -B qa/submit/native.py "$HOST_JNI_DIR/libbloodsession.so" from the source root using the matching Linux build. Use [the synthetic page](../qa/submit/search.html) on an authorized fixture origin. Tap the label, enter a non-sensitive query, check encoding and the complete same-origin URL, then cancel. Expect no submission. Repeat with approval and expect one GET. Check denied taps on blocked forms, overlapping controls and old frames after navigation. No external site acceptance, provider execution or physical-device result is implied.
