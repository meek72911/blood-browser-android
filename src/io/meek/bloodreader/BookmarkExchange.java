package io.meek.bloodreader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;

/** Text interchange only. The owning UI requests explicit consent before import or export.
 * No URLs are fetched and no changes are applied until the entire document validates. */
final class BookmarkExchange {
    static final int MAX_MARKS=64;
    static final int MAX_BYTES=MAX_MARKS*(RouteGate.MAX_URL+2);

    private BookmarkExchange(){}

    private static IOException invalid(){
        return new IOException("Invalid bookmark document");
    }

    private static void accept(LinkedHashSet<String> marks,String line)throws IOException{
        if(line==null||line.length()==0||line.length()>RouteGate.MAX_URL)throw invalid();
        String canonical;
        try{
            canonical=RouteGate.absolute(line).toASCIIString();
        }catch(IOException|RuntimeException rejected){
            throw invalid();
        }
        // Never use the omnibox parser on imported content. No implicit search or URL repair.
        if(!line.equals(canonical))throw invalid();
        marks.add(canonical);
    }

    /** Consume at most MAX_BYTES + 1 bytes. The caller owns the stream. */
    static String[] decode(InputStream in)throws IOException{
        if(in==null)throw invalid();
        byte[] data=new byte[MAX_BYTES+1];
        int count=0;
        String text;
        try{
            while(count<data.length){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                int n=in.read(data,count,Math.min(4096,data.length-count));
                if(n==-1)break;
                if(n<=0||n>data.length-count)throw invalid();
                count+=n;
            }
            if(count==0||count>MAX_BYTES)throw invalid();
            text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data,0,count)).toString();
        }catch(InterruptedIOException interrupted){
            throw new InterruptedIOException("Bookmark read interrupted");
        }catch(IOException|RuntimeException failure){
            // Provider exceptions may contain a URI, filename or source content.
            throw invalid();
        }
        LinkedHashSet<String> marks=new LinkedHashSet<>();
        int records=0;
        for(int start=0;start<text.length();){
            if(++records>MAX_MARKS)throw invalid();
            int lf=text.indexOf('\n',start);
            int end=lf<0?text.length():lf;
            if(lf>=0&&end>start&&text.charAt(end-1)=='\r')end--;
            if(end-start>RouteGate.MAX_URL)throw invalid();
            accept(marks,text.substring(start,end));
            if(lf<0)break;
            start=lf+1;
        }
        return marks.toArray(new String[0]);
    }

    static byte[] encode(String[] webMarks)throws IOException{
        if(webMarks==null||webMarks.length==0||webMarks.length>MAX_MARKS)throw invalid();
        LinkedHashSet<String> marks=new LinkedHashSet<>();
        for(String line:webMarks)accept(marks,line);
        StringBuilder text=new StringBuilder();
        for(String mark:marks)text.append(mark).append('\n');
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }
}
