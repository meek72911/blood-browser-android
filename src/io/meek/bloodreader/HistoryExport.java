package io.meek.bloodreader;

import java.io.IOException;
import java.net.URI;

/** Current normal tab through the selected entry, oldest first. Never export paths. */
final class HistoryExport {
    private HistoryExport(){}
    static String preview(BrowserState browser,boolean privateMode){
        if(privateMode||browser==null)return "";
        BrowserState.Tab tab=browser.active();
        if(tab.history.isEmpty()||tab.history.size()>BrowserState.MAX_HISTORY||
           tab.at<0||tab.at>=tab.history.size()||tab.current().noStore)return "";
        StringBuilder sites=new StringBuilder();
        for(int i=0;i<=tab.at;i++){
            BrowserState.Entry e=tab.history.get(i);
            if(e.noStore||e.route!=BrowserState.LIVE||e.url==null)continue;
            try{
                URI u=RouteGate.absolute(e.url);
                if(u.getRawQuery()!=null||!e.url.equals(u.toASCIIString()))continue;
                sites.append(RouteGate.origin(u)).append("/\n");
            }catch(IOException|RuntimeException malformed){/* Skip without logging. */}
        }
        return sites.toString();
    }
}
