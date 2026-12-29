# Reviewing image requests one at a time

This extends [manual image loading](IMAGE-REF.md). Open [the synthetic page](../qa/device/image-choice.html) on a controlled HTTPS origin. The first URL is foreign. The next two should appear separately. Choosing the latter must show its full URL before any request. An approved green PNG should paint the third square only. Try Cancel, Back, Stop, rotation, tab change, private browsing, no-store and a page with restrictive CSP. The control must stay unavailable or the pending approval must expire. Use synthetic public assets only.

Blood command 15 enumerates the first four eligible image nodes. Reply data is at most 2048 literal source bytes and four consecutive lengths. The renderer's positive 64-bit reply sequence is the ticket. The Activity checks the declaration against its own document and filters each URL separately. Two accepted destinations that resolve to the same URL make the list ambiguous. A slot represents a renderer choice. The browser does not trust it as proof of HTML order, and only the shown address can be requested.

Command 14 uses the same document generation, the ticket in field 6 and the original one-based slot in field 4. Zero and no data cancel. A second review replaces the first. A valid submission consumes the ticket even if PNG decoding fails. Each ticket can deliver one bounded PNG. Command 13 is retained for compatibility with callers limited to one PNG per document. Repaint follows successful insertion. No networking occurs in the renderer. Dismissal revokes the browser's approval immediately and requests cleanup on the worker. A new document discards old state.

Use Blood 0.0.25 and the matching Linux shared libraries as described in the repository README. After preparing Java classes and setting HOST_JNI_DIR to the matching Linux JNI directory, run from the repository root with an available JDK and Python 3.

~~~bash
d=$(mktemp -d)
python3 -B qa/image-list/test.py "$HOST_JNI_DIR/libbloodsession.so" "$d/wire.bin"
javac -proc:none -cp out/classes -d "$d" qa/image-list/*.java qa/PngQA.java src/io/meek/bloodreader/RetainedWorker.java
java -cp "$d:out/classes" io.meek.bloodreader.ImageChoicesTest "$d/wire.bin"
LD_LIBRARY_PATH="$HOST_JNI_DIR" java -Xcheck:jni -Xss8m -Xmx128m -Djava.library.path="$HOST_JNI_DIR" -cp "$d:out/classes" io.meek.bloodreader.ReviewJNI
~~~

The test commands exercise host behavior only. See [the overlay regression](../qa/overlay/check.sh) to compare this version with the previous host library. Neither run verifies Android Binder, actual Android TLS, GPU presentation or device performance.

## Repeated selection

Run python3 -B qa/device/prepare_images.py out/choice-origin to generate a fresh fixture folder for an authorized test origin. After an insertion reopen the menu. Each successful choice disappears from the next review. A new ticket can assign the same slot number to a different remaining URL. Check that choosing the second image after the third preserves the third square. The original four-node prefix never slides to reveal a fifth. Command 15 limits total accepted compressed bytes to 12,288 and total pixels to 16,384. A failed attempt consumes browser request budget but no retained image budget. At most four user-confirmed attempts per in-memory document, with a 12 KiB body limit per attempt.

The browser suspends interaction during uncertain frame replacement and can retry painting without repeating the transfer. The renderer keeps fixed-size layout geometry. It still paints a viewport. Use python3 -B qa/gallery/gallery.py "$HOST_JNI_DIR/libbloodsession.so" for the host regression. See qa/gallery/parity.py for full-buffer comparisons with command 13 in the previous build.
