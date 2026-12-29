package io.meek.bloodreader;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** A restricted, same-origin GET destination. The owner verifies the current document,
 * simple search semantics and explicit user consent. No DOM value, network or logging. */
final class SearchForm {
    final String origin;
    final String field;
    final String action;

    private SearchForm(String origin, String field, String action) {
        this.origin = origin;
        this.field = field;
        this.action = action;
    }

    private static IOException denied() { return new IOException("Unsupported search form"); }

    private static String utf8(byte[] bytes, int offset, int length) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, offset, length)).toString();
    }

    private static boolean unsafe(int cp) {
        return Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT ||
                Character.getType(cp) == Character.SURROGATE || cp == 0x2028 || cp == 0x2029 ||
                cp == '\\' || cp == 0xfffd;
    }

    // Inspect percent escapes as UTF-8 without changing the exact bytes sent. This path
    // subset permits escaped spaces and UTF-8 but refuses encoded ASCII separators,
    // dot aliases, double-escapes, path parameters and repeated slashes.
    private static void checkComponent(String raw, boolean path) throws IOException {
        if (path && (raw.contains("//") || raw.equals("/.") || raw.equals("/..") ||
                raw.endsWith("/.") || raw.endsWith("/..") ||
                raw.contains("/./") || raw.contains("/../"))) throw denied();
        byte[] bytes = new byte[raw.length()];
        int size = 0;
        for (int i=0; i<raw.length(); i++) {
            int c = raw.charAt(i);
            if (c < 33 || c > 126) throw denied();
            if (c == '%') {
                if (i+2 >= raw.length()) throw denied();
                char hi = raw.charAt(++i), lo = raw.charAt(++i);
                int a = Character.digit(hi, 16), b = Character.digit(lo, 16);
                if (hi > 127 || lo > 127 || a < 0 || b < 0) throw denied();
                c = a*16+b;
                if (path && c < 128 && c != 32) throw denied();
            } else if (path && !((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') ||
                    (c >= 'A' && c <= 'Z') || "/._~-".indexOf(c) >= 0)) throw denied();
            bytes[size++] = (byte)c;
        }
        String decoded = utf8(bytes, 0, size);
        for (int i=0; i<decoded.length();) {
            int cp = decoded.codePointAt(i);
            if (unsafe(cp)) throw denied();
            i += Character.charCount(cp);
        }
    }

    /** The payload is exactly actionLength bytes followed by nameLength bytes. */
    static SearchForm inspect(String base, byte[] payload, int actionLength, int nameLength) throws IOException {
        if (base == null || base.isEmpty() || base.length() > RouteGate.MAX_URL ||
                payload == null || payload.length > RouteGate.MAX_URL ||
                actionLength < 0 || actionLength >= payload.length ||
                nameLength < 1 || nameLength > 8 || payload.length-actionLength != nameLength)
            throw denied();
        try {
            byte[] snapshot = payload.clone();
            String raw = utf8(snapshot, 0, actionLength);
            String field = utf8(snapshot, actionLength, nameLength);
            if (!field.matches("q|query|s|search|term|keyword|keywords")) throw denied();

            URI page = RouteGate.absolute(base);
            if (!page.toASCIIString().equals(base)) throw denied();
            String origin = RouteGate.origin(page);
            String path = page.getRawPath();
            if (path.isEmpty()) path = "/";
            checkComponent(path, true);
            if (page.getRawQuery() != null) checkComponent(page.getRawQuery(), false);

            if (raw.startsWith("https://")) {
                URI explicit = RouteGate.absolute(raw);
                if (!origin.equals(RouteGate.origin(explicit)) || explicit.getRawQuery() != null ||
                        !raw.equals(explicit.toASCIIString())) throw denied();
                path = explicit.getRawPath();
                if (path.isEmpty()) path = "/";
            } else if (!raw.isEmpty()) {
                // Resolve only simple paths. Never treat // as another authority, invoke
                // search heuristics, unwrap a redirector or inherit the document's query.
                path = raw.startsWith("/") ? raw : path.substring(0, path.lastIndexOf('/')+1) + raw;
            }
            checkComponent(path, true);
            String target = origin + path;
            if (target.length() + field.length() + 3 > RouteGate.MAX_URL) throw denied();
            URI verified = RouteGate.absolute(target);
            if (!origin.equals(RouteGate.origin(verified)) || verified.getRawQuery() != null ||
                    !target.equals(verified.toASCIIString())) throw denied();
            return new SearchForm(origin, field, target);
        } catch (IOException | IllegalArgumentException invalid) {
            throw denied();
        }
    }

    /** Encode exactly one locally typed value. Preserve spaces, plus signs and Unicode. */
    RouteGate.Approved submit(String typed) throws IOException {
        if (typed == null || typed.isEmpty() || typed.length() > RouteGate.MAX_QUERY_CHARS)
            throw denied();
        boolean visible = false;
        for (int i=0; i<typed.length();) {
            int cp = typed.codePointAt(i);
            if (unsafe(cp)) throw denied();
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) visible = true;
            i += Character.charCount(cp);
        }
        if (!visible || typed.getBytes(StandardCharsets.UTF_8).length > RouteGate.MAX_QUERY_BYTES)
            throw denied();
        try {
            String destination = action + "?" + field + "=" + URLEncoder.encode(typed, "UTF-8");
            RouteGate.Approved route = RouteGate.approveUrl(destination);
            if (!origin.equals(route.origin) || !destination.equals(route.url.toASCIIString())) throw denied();
            return route;
        } catch (IOException | IllegalArgumentException invalid) {
            throw denied();
        }
    }
}
