# Scrolling plain articles

This document describes the integer path. See [the 2.75× exception](FRACTIONAL-SCROLL.md) for separately verified physical row selection.

A fresh network document can opt into row reuse for the life of its current renderer and entry. A conservative markup check accepts a small subset of lowercase tags with a paragraph. It excludes interactive content, styles and images. Private, cached, no-store and query-bearing pages are ineligible. This hint never authorizes a network request.

The view must fit the native raster exactly at an integer scale. The frame budget allows three cached tiles and one incoming decode with a combined limit of six million pixels, excluding worker memory, shared mappings and GPU storage. A drag or fling may request a neighboring tile. At rest the app requests the exact final viewport and keeps one frame. A page change, renderer disconnect or timeout invalidates prefetched frames. Short gestures may do extra work. Slow paints can lag behind a drag.

## Host reproduction

After compiling the app classes with the documented prerequisites, use a desktop JDK with assertions enabled. For the second check provide an absolute path to the matching Linux Blood session library with an embedded font.

```sh
cd qa/scroll
javac -cp ../../out/classes -d ../../out/testclasses PolicyTest.java
java -ea -cp ../../out/classes:../../out/testclasses io.meek.bloodreader.PolicyTest
python3 -B parity.py "$HOST_RENDER_SO"
```

The drained policy fixture selects five paint origins for 97 positions. The pixel comparison uses a Linux native callback. Forced row assembly at 2.75× is an intentional negative control. It produced 91 mismatched frames out of 97. Actual presentation timing, memory pressure, device text quality and Android Canvas sampling remain unmeasured.
