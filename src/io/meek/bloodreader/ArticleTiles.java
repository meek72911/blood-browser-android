package io.meek.bloodreader;

/** Only uncomplicated, unstyled article markup can reuse rows while dragging.
 * This is a conservative rendering hint, never a trust or network authorization. */
final class ArticleTiles {
    private static final String[] TAGS={"html","head","title","body","article","main","section","p","div","span",
        "h1","h2","h3","h4","h5","h6","b","i","u","s","strong","em","small","blockquote","pre","code","br","hr"};
    private static boolean region(byte[] data,int start,int end,String value){
        if(end-start!=value.length())return false;
        for(int i=0;i<value.length();i++)if(data[start+i]!=value.charAt(i))return false;
        return true;
    }
    private static boolean tag(byte[] data,int start,int end){
        if(region(data,start,end,"!doctype html")||region(data,start,end,"html lang=\"en\"")||
           region(data,start,end,"meta charset=\"utf-8\""))return true;
        if(start<end&&data[start]=='/')start++;
        for(String allowed:TAGS)if(region(data,start,end,allowed))return true;
        return false;
    }
    static boolean simple(byte[] html){
        if(html==null||html.length==0||html.length>65536)return false;
        boolean paragraph=false;
        for(int i=0;i<html.length;i++){
            if(html[i]==0)return false;
            if(html[i]!='<')continue;
            int start=++i;
            while(i<html.length&&html[i]!='>'&&i-start<=24)i++;
            if(i>=html.length||html[i]!='>'||!tag(html,start,i))return false;
            if(region(html,start,i,"p"))paragraph=true;
        }
        return paragraph;
    }
    final int epoch;
    private final Object renderer,entry;
    private final byte[] source;
    ArticleTiles(int epoch,Object renderer,Object entry,byte[] source){
        this.epoch=epoch;this.renderer=renderer;this.entry=entry;this.source=source;
    }
    boolean current(int version,Object owner,Object active,byte[] live){
        return owner!=null&&owner==renderer&&active==entry&&live==source&&epoch==version;
    }
    static int request(TileCoverage coverage,int desired,int direction,boolean moving){
        return coverage.request(desired,direction,moving);
    }
}
