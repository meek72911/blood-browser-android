package io.meek.bloodreader;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class SearchFormTest {
    private static final String ORIGIN = "https://example.org";
    private static final String BASE = ORIGIN + "/docs/item?old=synthetic&key=discard";
    private static int checks;
    private interface Attempt { void run() throws IOException; }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static String fill(char value, int n) {
        char[] chars = new char[n];
        Arrays.fill(chars, value);
        return new String(chars);
    }
    private static void ok(boolean condition) {
        if (!condition) throw new AssertionError("unexpected result at " + checks);
        checks++;
    }
    private static void reject(Attempt call) {
        try {
            call.run();
            throw new AssertionError("accepted invalid case at " + checks);
        } catch (IOException expected) {
            ok("Unsupported search form".equals(expected.getMessage()) && expected.getCause() == null);
        }
    }
    private static SearchForm form(String base, String action, String field) throws IOException {
        return SearchForm.inspect(base, bytes(action+field), bytes(action).length, bytes(field).length);
    }
    private static void accepted(String base, String action, String field, String path) throws IOException {
        SearchForm candidate = form(base, action, field);
        ok(ORIGIN.equals(candidate.origin));
        ok(field.equals(candidate.field));
        ok((ORIGIN+path).equals(candidate.action));
        String expected = ORIGIN+path+"?"+field+"=a+b";
        RouteGate.Approved route = candidate.submit("a b");
        ok(ORIGIN.equals(route.origin));
        ok(expected.equals(route.initial(expected).toASCIIString()));
    }
    private static void encode(SearchForm candidate, String input, String encoded) throws IOException {
        RouteGate.Approved route = candidate.submit(input);
        ok((ORIGIN+"/find?q="+encoded).equals(route.url.toASCIIString()));
        ok(input.equals(URLDecoder.decode(route.url.getRawQuery().substring(2),"UTF-8")));
        ok(route.url.getRawQuery().indexOf('&') < 0 && route.url.getRawFragment() == null);
    }

    private static void ordinary() throws IOException {
        // DOM fixture <form role='search' action='/find' method='get'><input type='search'
        // name='q'><button type='submit'>Search</button></form>. Only the two fields cross IPC.
        byte[] payload = bytes("/findq");
        SearchForm candidate = SearchForm.inspect(BASE, payload, 5, 1);
        Arrays.fill(payload, (byte)'z');
        ok("/find".equals(candidate.action.substring(ORIGIN.length())));
        for (String field : new String[]{"q","query","s","search","term","keyword","keywords"})
            accepted(BASE, "/find", field, "/find");
        accepted(BASE, "", "q", "/docs/item");
        accepted(ORIGIN, "", "q", "/");
        accepted(ORIGIN+"?legacy=%2B", "", "q", "/");
        accepted(BASE, "find", "q", "/docs/find");
        accepted(BASE, "v1/find.php", "s", "/docs/v1/find.php");
        accepted(ORIGIN+"/root/", "find", "q", "/root/find");
        accepted(BASE, ORIGIN, "q", "/");
        accepted(BASE, ORIGIN+"/find", "q", "/find");
        accepted(BASE, "/find%20here/%E0%A4%95", "q", "/find%20here/%E0%A4%95");
        accepted(BASE, "/find.1-_/~", "q", "/find.1-_/~");
        encode(candidate, "a+b c", "a%2Bb+c");
        encode(candidate, "  two  words  ", "++two++words++");
        encode(candidate, "++", "%2B%2B");
        encode(candidate, "C++ & a=b", "C%2B%2B+%26+a%3Db");
        encode(candidate, "a?b#c/%20;:", "a%3Fb%23c%2F%2520%3B%3A");
        encode(candidate, "%2B", "%252B");
        encode(candidate, "012aZ*-._~!", "012aZ*-._%7E%21");
        encode(candidate, "क 🐝 café", "%E0%A4%95+%F0%9F%90%9D+caf%C3%A9");
        encode(candidate, "e\u0301", "e%CC%81");
        encode(candidate, "https://other.example/?a=1&b=2", "https%3A%2F%2Fother.example%2F%3Fa%3D1%26b%3D2");
        RouteGate.Approved route = candidate.submit("synthetic");
        try { route.redirect(route.url, "https://other.example/", 1); throw new AssertionError("redirect"); }
        catch (IOException expected) { checks++; }
        try { route.initial(ORIGIN+"/find?q=other"); throw new AssertionError("retargeted"); }
        catch (IOException expected) { checks++; }
    }

    private static void invalidInputs() throws IOException {
        for (String base : new String[]{null, "", "about:blank", "http://example.org/", "https://user@example.org/",
                "https://example.org:443/", "https://127.0.0.1/", "https://a.local/", "https://EXAMPLE.org/",
                ORIGIN+"/x/../item", ORIGIN+"/x/%2E/other", ORIGIN+"/a//b", ORIGIN+"/a%2fb", ORIGIN+"/a#x",
                ORIGIN+"/?q=%ff", ORIGIN+"/?q=%C2%80", ORIGIN+"/?q=%0D", ORIGIN+"/"+fill('x',2048)})
            reject(() -> form(base,"/find","q"));
        for (String action : new String[]{"?q=bad", "?", "/find?", "find?q=x", "/search?csrf=x", ORIGIN+"/find?x=y",
                "#", "/next#fragment", "https:find", "HTTPS://example.org/", "mailto:user@example.org", "data:,",
                "content://example.org/find", "file:///find", "javascript:alert(1)", "intent://example.org/",
                "http://example.org/find", "//example.org/find", "//other.example/", "///other.example/",
                "https://example.org.evil.example/", "https://a.example.org/", "https://other.example/",
                "https://example.org@other.example/", "https://s:p@example.org/", "https://example.org:443/",
                "https://example.org%2fother.example/", "https://example.org//find", "https://example.org/../find",
                "a//b", "a/./b", "./find", "../find", "..", ".", "a/.", "a/..", "/;/find", "/a;v=1",
                "a\\b", "/\nfind", "/\t", "/\u0000", " find", "/find ", "/café", "/\u202e", "/foo%2fbar",
                "/%5C", "/%3F", "/%23", "/%00", "/%09", "/%0d", "/%7F", "/%40", "/%3A", "/%2E",
                "/%2e%2e", "/.%2e", "/%252f", "/%252E", "/%26", "/%", "/%a", "/%GG", "/%FF", "/%C0%AF",
                "/%C2%80", "/%E2%80%AE", "/%E2%80%A8", "/%ED%A0%80", "/%ef%bf%bd"})
            reject(() -> form(BASE,action,"q"));
        for (String field : new String[]{"", "Q", "Query", "q ", "q\n", "q=a", "q&next", "%71", "s[0]",
                "password", "csrf", "token", "value", "q\0", "searching", "क", "q\u202e"})
            reject(() -> form(BASE,"/find",field));
        SearchForm candidate = form(BASE,"/find","q");
        for (String typed : new String[]{null,"","  ","\u00a0","q\n","q\r","q\0","q\t","q\\","q\u007f",
                "\u0080","\u2028","\u2029","\u202eabc","\ufeff","abc\ud800","\udc00","x\ufffd",
                fill('a',301), fill('é',257), fill('क',171)})
            reject(() -> candidate.submit(typed));
    }

    private static void bounds() throws IOException {
        reject(() -> SearchForm.inspect(BASE,null,0,1));
        reject(() -> SearchForm.inspect(BASE,new byte[0],0,0));
        for (int[] pair : new int[][]{{-1,2},{1,-1},{0,0},{2,1},{0,2},{Integer.MAX_VALUE,2},
                {Integer.MIN_VALUE,1},{1,Integer.MAX_VALUE},{Integer.MIN_VALUE,Integer.MIN_VALUE+1}})
            reject(() -> SearchForm.inspect(BASE,bytes("q"),pair[0],pair[1]));
        reject(() -> SearchForm.inspect(BASE,bytes("/findqx"),5,1));
        reject(() -> SearchForm.inspect(BASE,new byte[2049],2048,1));
        reject(() -> SearchForm.inspect(BASE,new byte[]{(byte)0xc0,(byte)0xaf,'q'},2,1));
        reject(() -> SearchForm.inspect(BASE,new byte[]{'/',(byte)0xe2,(byte)0x82},1,2));
        reject(() -> SearchForm.inspect(BASE,bytes("éq"),1,2));
        SearchForm normal = form(BASE,"/find","q");
        ok(normal.submit(fill('x',300)).url.getRawQuery().length() == 302);
        ok(normal.submit(fill('é',256)).url.getRawQuery().length() == 1538);
        String path = "/"+fill('X',2048-ORIGIN.length()-5);
        SearchForm exact = form(BASE,path,"q");
        ok(exact.submit("x").url.toASCIIString().length() == 2048);
        reject(() -> exact.submit("xx"));
        reject(() -> exact.submit("+"));
        reject(() -> form(BASE,path+"x","q"));
        reject(() -> form(BASE,"/"+fill('x',2046),"q"));
    }

    public static void main(String[] args) throws Exception {
        ordinary();
        invalidInputs();
        bounds();
        System.out.println("PASS "+checks+" bounded same-origin search GET checks (host only, no network)");
    }
}
