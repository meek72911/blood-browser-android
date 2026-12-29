package io.meek.bloodreader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Inert source export for one already-cached document. No URL, file, provider or network access. */
final class DocumentExport {
    private static final int MAX_BYTES=64*1024;
    private static final int CHUNK=4096;
    private static final String HEX="0123456789abcdef";

    private DocumentExport(){}

    /** Capture before opening the system picker so switching tabs cannot change the export. */
    static Snapshot snapshot(byte[] html)throws IOException{
        return capture(html,MAX_BYTES,"blood-page.txt");
    }

    /** Only for plain text already validated by BookmarkExchange.encode. */
    static Snapshot bookmarks(byte[] encoded)throws IOException{
        return capture(encoded,64*(2048+2),"blood-bookmarks.txt");
    }

    /** Bounded site-only text previously shown in the history preview. */
    static Snapshot history(String sites)throws IOException{
        final int limit=32*263; // HTTPS scheme, 253 DNS bytes, slash and newline
        if(sites==null||sites.length()>limit)throw new IOException("History size");
        return capture(sites.getBytes(StandardCharsets.UTF_8),limit,"blood-tab-history.txt");
    }

    private static Snapshot capture(byte[] html,int max,String suggestedName)throws IOException{
        if(html==null||html.length==0||html.length>max)
            throw new IOException("No exportable source");
        byte[] copy=html.clone();
        try{
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(copy));
        }catch(CharacterCodingException e){
            throw new IOException("Invalid UTF-8 source");
        }
        return new Snapshot(copy,suggestedName);
    }

    /** Fail closed if the selected provider cannot confirm a plain text destination.
     * This guards accidental format changes, not malicious providers or external viewers. */
    static boolean safeDestination(String displayName,String mimeType){
        if(displayName==null||!"text/plain".equalsIgnoreCase(mimeType))return false;
        int length=displayName.length();
        if(length<=4||length>255||!displayName.regionMatches(true,length-4,".txt",0,4))return false;
        if(displayName.charAt(0)=='.'||Character.isWhitespace(displayName.charAt(0)))return false;
        for(int i=0;i<length;){
            int c=displayName.codePointAt(i);
            i+=Character.charCount(c);
            int type=Character.getType(c);
            if(c=='/'||c=='\\'||c==':'||Character.isISOControl(c)||
               type==Character.FORMAT||type==Character.SURROGATE||
               type==Character.LINE_SEPARATOR||type==Character.PARAGRAPH_SEPARATOR)return false;
        }
        return true;
    }

    private static String digest(byte[] source)throws IOException{
        try{
            byte[] bytes=MessageDigest.getInstance("SHA-256").digest(source);
            StringBuilder result=new StringBuilder(64);
            for(byte b:bytes)result.append(HEX.charAt((b&255)>>>4)).append(HEX.charAt(b&15));
            return result.toString();
        }catch(NoSuchAlgorithmException unavailable){
            throw new IOException("SHA-256 unavailable");
        }
    }

    private static void check(AtomicBoolean cancelled,int written)throws InterruptedIOException{
        if(cancelled.get()||Thread.currentThread().isInterrupted()){
            InterruptedIOException interrupted=new InterruptedIOException("Export cancelled");
            interrupted.bytesTransferred=written;
            throw interrupted;
        }
    }

    static final class Snapshot {
        private final byte[] source;
        final String filename;
        final String sha256;
        final int size;

        private Snapshot(byte[] bytes,String suggestedName)throws IOException{
            source=bytes;
            size=bytes.length;
            sha256=digest(bytes);
            filename=suggestedName;
        }

        /** Read at most size+1 bytes to detect truncation, corruption and stale tails.
         * Caller owns close. Avoid available(), provider metadata and unbounded reads. */
        void verify(InputStream in)throws IOException{
            if(in==null)throw new IOException("Readback unavailable");
            byte[] buffer=new byte[Math.min(CHUNK,size)];
            int offset=0;
            while(offset<size){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Readback cancelled");
                int limit=Math.min(size-offset,buffer.length);
                int count=in.read(buffer,0,limit);
                if(count<=0||count>limit)throw new IOException("Incomplete readback");
                for(int i=0;i<count;i++){
                    if(buffer[i]!=source[offset+i])throw new IOException("Readback mismatch");
                }
                offset+=count;
            }
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Readback cancelled");
            if(in.read()!=-1)throw new IOException("Unexpected trailing bytes");
        }

        /** Caller owns close, including when write or flush fails. No implicit retry. */
        void write(OutputStream out,AtomicBoolean cancelled)throws IOException{
            if(out==null||cancelled==null)throw new IOException("Export unavailable");
            byte[] buffer=new byte[Math.min(CHUNK,size)];
            int offset=0;
            while(offset<size){
                check(cancelled,offset);
                int n=Math.min(buffer.length,size-offset);
                System.arraycopy(source,offset,buffer,0,n);
                out.write(buffer,0,n);
                offset+=n;
            }
            check(cancelled,offset);
            out.flush();
            check(cancelled,offset);
        }
    }
}
