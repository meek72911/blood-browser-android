package io.meek.bloodreader;

import java.net.URI;
import java.util.Locale;

/** Built-in, owner-controlled main navigation veto. A non-match never grants access.
 * No code or rules from pages, no browsing history, no extension runtime. */
final class TrackerBlocker {
    static final int ABSENT=0, DISABLED=1, ENABLED=2;
    private static final String[] ROOTS={
        "google-analytics.com", "doubleclick.net", "googlesyndication.com"
    };

    private TrackerBlocker(){}
    static int ruleCount(){return ROOTS.length;}
    static int state(int stored){
        return stored==DISABLED||stored==ENABLED ? stored : ABSENT;
    }
    static int install(int current){
        return state(current)==ABSENT ? DISABLED : current;
    }
    static int enable(int current){
        return state(current)==ABSENT ? ABSENT : ENABLED;
    }
    static int disable(int current){
        return state(current)==ABSENT ? ABSENT : DISABLED;
    }
    static int remove(int current){return ABSENT;}

    /** Caller supplies the final approved URL, after decoding any search-result wrapper. */
    static boolean blocks(int current,URI url){
        if(current!=ENABLED||url==null||!"https".equalsIgnoreCase(url.getScheme()))return false;
        String host=url.getHost();
        if(host==null)return false;
        host=host.toLowerCase(Locale.ROOT);
        for(String root:ROOTS){
            if(host.equals(root)||host.endsWith("."+root))return true;
        }
        return false;
    }
}
