package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;


/** Plain text only. Never feed this untrusted result back to a markup interpreter. */
final class ReadingView {
    static final int MAX_QUERY=256;
    private static final int LIMIT=65536;
    private ReadingView(){}

    static String extract(byte[] html){
        if(html==null||html.length==0||html.length>LIMIT)return "";
        try{
            String s=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(html)).toString();
            return new Extractor(s).run();
        }catch(CharacterCodingException invalid){return "";}
    }

    private static boolean alpha(char c){
        return (c>='A'&&c<='Z')||(c>='a'&&c<='z');
    }
    private static boolean space(char c){
        return c==' '||c=='\t'||c=='\n'||c=='\r'||c=='\f';
    }
    private static boolean block(String name){
        switch(name){
            case "p":case "br":case "hr":case "div":case "main":case "header":case "footer":
            case "h1":case "h2":case "h3":case "h4":case "h5":case "h6":case "figure":
            case "figcaption":case "nav":case "aside":case "section":case "article":case "li":
            case "dt":case "dd":case "blockquote":case "tr":case "table":case "pre":
            case "address":case "summary":case "details":return true;
            default:return false;
        }
    }
    private static boolean raw(String name){
        switch(name){
            case "script":case "style":case "title":case "textarea":case "iframe":
            case "xmp":case "noembed":case "noframes":return true;
            default:return false;
        }
    }
    private static boolean empty(String name){
        switch(name){
            case "area":case "base":case "br":case "col":case "embed":case "hr":
            case "img":case "input":case "link":case "meta":case "param":
            case "source":case "track":case "wbr":return true;
            default:return false;
        }
    }

    private static int entity(String key){
        switch(key){
            case "AMP":case "amp":return '&';
            case "LT":case "lt":return '<';
            case "GT":case "gt":return '>';
            case "QUOT":case "quot":return '"';
            case "apos":return 39;
            case "nbsp":case "emsp":case "ensp":case "thinsp":return ' ';
            case "ndash":return 0x2013;
            case "mdash":return 0x2014;
            case "hellip":return 0x2026;
            case "lsquo":return 0x2018;
            case "rsquo":return 0x2019;
            case "ldquo":return 0x201c;
            case "rdquo":return 0x201d;
            case "copy":return 0xa9;
            case "reg":return 0xae;
            case "euro":return 0x20ac;
            case "bull":return 0x2022;
            case "eacute":return 0xe9;
            default:break;
        }
        if(!key.startsWith("#"))return -1;
        boolean hex=key.startsWith("#x")||key.startsWith("#X");
        int at=hex?2:1,value=0;
        if(at==key.length())return -1;
        for(;at<key.length();at++){
            char c=key.charAt(at);
            int d=Character.digit(c,hex?16:10);
            if(d<0||c>127)return -1;
            value=value*(hex?16:10)+d;
            if(value>0x10ffff)return 0xfffd;
        }
        if(value==0||(value>=0xd800&&value<=0xdfff))return 0xfffd;
        return value;
    }

    private static final class Extractor {
        final String s;
        final int n;
        final StringBuilder out=new StringBuilder();
        int i,depth,pre;
        String suppressed;
        char pending;
        Extractor(String text){s=text;n=s.length();}

        String run(){
            while(i<n){
                if(s.charAt(i)=='<'&&tag())continue;
                if(depth!=0){i++;continue;}
                int cp=s.codePointAt(i);
                i+=Character.charCount(cp);
                if(cp=='&'){
                    // Cap the lookahead even when every source byte is an ampersand.
                    int j=i;
                    while(j<n&&j-i<16&&s.charAt(j)!=';')j++;
                    if(j<n&&s.charAt(j)==';'){
                        int value=entity(s.substring(i,j));
                        if(value>=0){cp=value;i=j+1;}
                    }
                }
                if(cp=='\r'&&i<n&&s.charAt(i)=='\n'){i++;cp='\n';}
                if(cp==0xfeff||cp==0x200b||cp==0xad||
                        (cp>=0x202a&&cp<=0x202e)||(cp>=0x2066&&cp<=0x2069))continue;
                if(pre>0&&(cp=='\n'||cp=='\t'||cp==' '||cp=='\r')){
                    flush();out.appendCodePoint(cp=='\r'?'\n':cp);
                }else if(Character.isWhitespace(cp)||Character.isSpaceChar(cp)||Character.isISOControl(cp)){
                    if(pending==0)pending=' ';
                }else{
                    flush();out.appendCodePoint(cp);
                }
            }
            return out.toString();
        }
        void flush(){
            if(pending!=0&&out.length()!=0&&out.charAt(out.length()-1)!='\n')out.append(pending);
            pending=0;
        }
        int end(int pos){
            char quote=0;
            for(;pos<n;pos++){
                char c=s.charAt(pos);
                if(quote!=0){if(quote==c)quote=0;}
                else if(c=='\''||c=='"')quote=c;
                else if(c=='>')return pos;
            }
            return n;
        }
        boolean hidden(int a,int b){
            while(a<b){
                if(space(s.charAt(a))||s.charAt(a)=='/'){a++;continue;}
                int start=a++;
                while(a<b&&s.charAt(a)!='='&&!space(s.charAt(a))&&s.charAt(a)!='/')a++;
                String key=s.substring(start,a);
                if(key.equalsIgnoreCase("hidden"))return true;
                while(a<b&&space(s.charAt(a)))a++;
                if(a==b||s.charAt(a)!='=')continue;
                a++;
                while(a<b&&space(s.charAt(a)))a++;
                if(a==b)break;
                char quote=s.charAt(a);
                boolean quoted=quote=='\''||quote=='"';
                if(quoted)a++;
                int from=a;
                while(a<b&&(quoted?s.charAt(a)!=quote:!space(s.charAt(a))))a++;
                if(key.equalsIgnoreCase("aria-hidden")&&a-from==4&&s.regionMatches(true,from,"true",0,4))return true;
                if(quoted)a++;
            }
            return false;
        }
        void skipRaw(String name){
            String close="</"+name;
            for(;i<n;i++){
                int next=i+close.length();
                if(next<n&&s.charAt(i)=='<'&&s.regionMatches(true,i,close,0,close.length())&&
                        (space(s.charAt(next))||s.charAt(next)=='>'||s.charAt(next)=='/')){
                    i=Math.min(n,end(next)+1);
                    return;
                }
            }
        }
        boolean tag(){
            if(s.startsWith("<!--",i)){
                int close=s.indexOf("-->",i+4);i=close<0?n:close+3;return true;
            }
            int a=i+1;
            if(a==n)return false;
            if(s.charAt(a)=='!'||s.charAt(a)=='?'){i=Math.min(n,end(a)+1);return true;}
            boolean closing=s.charAt(a)=='/';
            if(closing)a++;
            if(a==n||!alpha(s.charAt(a)))return false;
            int j=a;
            while(j<n&&!space(s.charAt(j))&&s.charAt(j)!='>'&&s.charAt(j)!='/')j++;
            // HTML tag names only fold ASCII. Avoid context-dependent Unicode case mapping.
            StringBuilder tag=new StringBuilder(j-a);
            for(int k=a;k<j;k++){
                char c=s.charAt(k);
                tag.append(c>='A'&&c<='Z'?(char)(c+32):c);
            }
            String name=tag.toString();
            int b=end(j);
            i=Math.min(n,b+1);
            if(!closing&&raw(name)){skipRaw(name);return true;}
            if(depth>0){
                if(name.equals(suppressed))depth+=closing?-1:1;
                return true;
            }
            if(!closing&&!empty(name)&&(name.equals("template")||name.equals("noscript")||hidden(j,b))){
                suppressed=name;depth=1;return true;
            }
            if(name.equals("pre"))pre=closing?Math.max(0,pre-1):pre+1;
            if(block(name))pending='\n';
            else if((name.equals("td")||name.equals("th"))&&pending==0)pending=' ';
            return true;
        }
    }

    private static int fold(int cp){return Character.toLowerCase(Character.toUpperCase(cp));}

    /** Case-insensitive literal search with overlapping matches. Inclusive UTF-16 start, wrap once. */
    static int find(String text,String query,int from,boolean backwards){
        if(text==null||text.length()>LIMIT||query==null||query.isEmpty()||
                query.length()>MAX_QUERY||query.length()>text.length())return -1;
        int[] needle=new int[query.length()],prefix=new int[query.length()];
        int m=0;
        for(int i=0;i<query.length();){
            int cp=query.codePointAt(i);i+=Character.charCount(cp);
            if(cp>=0xd800&&cp<=0xdfff)return -1;
            needle[m++]=fold(cp);
        }
        for(int j=1,k=0;j<m;j++){
            while(k>0&&needle[k]!=needle[j])k=prefix[k-1];
            if(needle[j]==needle[k])k++;
            prefix[j]=k;
        }
        int wrap=-1,last=-1;
        for(int i=0,k=0;i<text.length();){
            int cp=text.codePointAt(i);i+=Character.charCount(cp);cp=fold(cp);
            while(k>0&&needle[k]!=cp)k=prefix[k-1];
            if(cp==needle[k])k++;
            if(k==m){
                int start=i-query.length();
                if(!backwards){
                    if(start>=from)return start;
                    if(wrap<0)wrap=start;
                }else{
                    if(start<=from)last=start;
                    else if(last>=0)return last;
                    wrap=start;
                }
                k=prefix[k-1];
            }
        }
        return last>=0?last:wrap;
    }
}
