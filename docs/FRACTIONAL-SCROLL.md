# Fractional scrolling on Android

Blood normally paints the exact viewport for fractional densities. At 2.75×, some simple articles can reuse two overlapping, already rendered viewports during a drag or fling. Android draws only rows that align exactly at both origins. The browser does not fetch additional resources or grant new site permissions to do this.

## Which pages qualify

MainActivity checks that the current live HTML came through the normal eligible network response path. The document must still have its original entry, source bytes by identity, renderer and version. Private browsing, no-store pages, cached responses, query URLs and pending document replacements are excluded. ArticleTiles accepts at most 64 KiB and requires a literal paragraph. It allows only a narrow set of plain markup, excluding links, forms, scripts, images, custom attributes and CSS. This filter is a rendering hint and grants no network authority.

The view must exactly fit a native raster at 2.75× with a CSS height of at least 32 pixels. Two committed Android bitmaps and one incoming decode must fit the existing six-million-pixel budget. Each bitmap can contain at most two million pixels. Worker memory, shared buffers and GPU resources are additional. A 1080-pixel view with a 1081-pixel raster uses the ordinary direct path. The physical screen model alone does not determine eligibility.

## How row reuse works

Suppose the first and second tiles start at CSS rows A and B, and the requested scroll is Y between them. The three positions must have the same remainder after division by four. At 2.75×, four CSS rows span exactly eleven physical rows. Only the speculative tile origin can be adjusted. The requested scroll is never rounded.

ExactRows skips 11 × ((Y − A) / 4) rows of the first bitmap and copies 11 × ((B − Y) / 4) rows to the top of the viewport. The second bitmap supplies the remaining rows from its origin. Both strips use equal source and destination dimensions. This avoids proportional rounding at the join and filtering during ordinary scrolling. An exact endpoint uses the whole corresponding tile. The temporary pinch preview uses the existing zoom transform.

An unsupported position keeps the previous display until a direct paint arrives. Ending motion or pausing requests one exact settled viewport. The browser validates the returned sequence, tile bounds, document version and renderer before combining frames. Changing documents, replacing content or losing the renderer invalidates reuse. A failed pair can be reopened from the current in-memory document without another network request.

## Validation limits

Host tests use synthetic text, including Latin and Devanagari. They compare full native RGBA output and separately verify Android draw rectangles and lifecycle behavior with Robolectric. Device-side GPU output, presentation timing and peak memory still need physical testing. A short swipe can cost an extra paint, and gestures that frequently change their remainder may get little reuse. The policy makes no refresh-rate guarantee.

Run `HOST_LIBS=/absolute/path/to/linux-jni ECJ=/absolute/path/to/ecj.jar bash qa/scroll/fractional.sh /absolute/fresh/output` with the matching Linux session library. The probe requires the recorded library hash. It checks every selected native frame and the production geometry helper. The Android Activity and physical device gates are separate.
