package io.meek.bloodreader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Pure check on a renderer hit. Run off the UI thread with the committed source bytes.
 * The owner still has to check the generation and obtain user confirmation before loading. */
final class HitDestination {
    private HitDestination(){}

    // The chooser can stop scanning after 64 links. Check the whole source for a possible
    // base element, including unusual slash-separated syntax. False positives fail closed.
    private static final Pattern BASE=Pattern.compile("<base(?=[\\t\\n\\f\\r />]|$)",Pattern.CASE_INSENSITIVE);

    private static IOException denied(){return new IOException("Unverified link destination");}

    private static String utf8(byte[] bytes)throws IOException{
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    // Inspect a single layer of percent escapes without altering the URL used for routing.
    // RouteGate already rejects raw non-ASCII characters and invalid hex escapes.
    private static void checkEscapes(String raw)throws IOException{
        if(raw.indexOf('%')<0)return;
        byte[] decoded=new byte[raw.length()];
        int n=0;
        for(int i=0;i<raw.length();i++){
            int c=raw.charAt(i);
            if(c=='%'){
                if(i+2>=raw.length())throw denied();
                int hi=Character.digit(raw.charAt(++i),16),lo=Character.digit(raw.charAt(++i),16);
                if(hi<0||lo<0)throw denied();
                c=(hi<<4)|lo;
            }
            decoded[n++]=(byte)c;
        }
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(decoded,0,n)).toString();
        for(int i=0;i<text.length();){
            int c=text.codePointAt(i);i+=Character.charCount(c);
            if(Character.isISOControl(c)||Character.getType(c)==Character.FORMAT||
               c==0x2028||c==0x2029)throw denied();
        }
    }

    static RouteGate.Approved resolve(String base,byte[] html,byte[] href)throws IOException{
        if(base==null||base.isEmpty()||base.length()>RouteGate.MAX_URL||
           html==null||html.length==0||html.length>SecureHttps.MAX_BODY||
           href==null||href.length==0||href.length>RouteGate.MAX_URL)throw denied();
        try{
            if(!RouteGate.absolute(base).toASCIIString().equals(base))throw denied();
            // The DOM has already interpreted character references. Do not decode HTML twice.
            String raw=utf8(href.clone());
            RouteGate.Approved hit=RouteGate.fromUserLink(base,raw);
            String target=hit.url.toASCIIString();
            checkEscapes(raw);
            checkEscapes(target);
            byte[] snapshot=html.clone();
            String source=utf8(snapshot);
            if(source.indexOf('\0')>=0||BASE.matcher(source).find())throw denied();
            for(NetworkDocument.Link candidate:NetworkDocument.links(base,snapshot)){
                // URI.equals folds percent-escape case. Require the exact chooser spelling.
                if(target.equals(candidate.route.url.toASCIIString()))return candidate.route;
            }
        }catch(IOException|IllegalArgumentException rejected){
            // Do not forward page content, query strings or parser details to UI or logs.
        }
        throw denied();
    }
}
