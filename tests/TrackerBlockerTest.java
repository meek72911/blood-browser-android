package io.meek.bloodreader;

import java.net.URI;

final class TrackerBlockerTest {
    static int count;
    static void check(boolean condition){if(!condition)throw new AssertionError("case "+count);count++;}
    public static void main(String[] args)throws Exception{
        URI ad=RouteGate.fromUserGo("ad.doubleclick.net").url;
        int state=TrackerBlocker.state(0);
        check(TrackerBlocker.ruleCount()==3);
        check(!TrackerBlocker.blocks(state,ad));
        check(TrackerBlocker.enable(state)==TrackerBlocker.ABSENT);
        check(TrackerBlocker.disable(state)==TrackerBlocker.ABSENT);
        state=TrackerBlocker.install(state);
        check(state==TrackerBlocker.DISABLED&&!TrackerBlocker.blocks(state,ad));
        state=TrackerBlocker.enable(state);
        check(state==TrackerBlocker.ENABLED&&TrackerBlocker.blocks(state,ad));
        check(TrackerBlocker.install(state)==state);
        for(String host:new String[]{"google-analytics.com","doubleclick.net","googlesyndication.com"}){
            check(TrackerBlocker.blocks(state,RouteGate.fromUserGo(host).url));
            check(TrackerBlocker.blocks(state,RouteGate.fromUserGo("foo.bar."+host+"/page").url));
            check(!TrackerBlocker.blocks(state,RouteGate.fromUserGo("not"+host).url));
            check(!TrackerBlocker.blocks(state,RouteGate.fromUserGo(host+".example.org").url));
            check(!TrackerBlocker.blocks(state,RouteGate.fromUserGo("example.org/"+host+"?target="+host).url));
        }
        check(TrackerBlocker.blocks(state,new URI("https://Ad.DoubleClick.Net/")));
        check(!TrackerBlocker.blocks(state,null));
        check(!TrackerBlocker.blocks(state,new URI("about:blank")));
        check(!TrackerBlocker.blocks(state,new URI("https://doubleclick.net@example.org/")));
        check(!TrackerBlocker.blocks(state,RouteGate.approveSearch("doubleclick.net").url));
        check(TrackerBlocker.blocks(state,RouteGate.fromUserLink(RouteGate.DDG+"fixture",
            "//duckduckgo.com/l/?uddg=https%3A%2F%2Fad.doubleclick.net%2F").url));
        state=TrackerBlocker.disable(state);
        check(state==TrackerBlocker.DISABLED&&!TrackerBlocker.blocks(state,ad));
        state=TrackerBlocker.remove(TrackerBlocker.enable(state));
        check(state==TrackerBlocker.ABSENT&&!TrackerBlocker.blocks(state,ad));
        check(TrackerBlocker.enable(state)==TrackerBlocker.ABSENT);
        check(TrackerBlocker.install(state)==TrackerBlocker.DISABLED);
        for(int invalid:new int[]{-1,3,Integer.MAX_VALUE}){
            check(TrackerBlocker.state(invalid)==TrackerBlocker.ABSENT);
            check(TrackerBlocker.enable(invalid)==TrackerBlocker.ABSENT);
            check(!TrackerBlocker.blocks(invalid,ad));
        }
        System.out.println("PASS "+count+" built-in tracker policy checks (no network or MV3 runtime)");
    }
}
