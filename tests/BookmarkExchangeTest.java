package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class BookmarkExchangeTest {
    static final String A="https://example.org/";
    static final String B="https://www.example.com/a?q=synthetic%20fixture";
    static int checks;
    interface Action { void run()throws IOException; }
    static void expect(boolean pass){
        if(!pass)throw new AssertionError("bookmark case "+(checks+1));
        checks++;
    }
    static void reject(Action action){
        try{action.run();throw new AssertionError("unexpected bookmark acceptance "+(checks+1));}
        catch(IOException expected){
            expect(expected.getCause()==null&&
                ("Invalid bookmark document".equals(expected.getMessage())||
                 "Bookmark read interrupted".equals(expected.getMessage())));
        }
    }
    static byte[] bytes(String text){return text.getBytes(StandardCharsets.UTF_8);}
    static String[] read(String text)throws IOException{
        return BookmarkExchange.decode(new ByteArrayInputStream(bytes(text)));
    }
    static String pad(String base,int length){
        char[] rest=new char[length-base.length()];
        Arrays.fill(rest,'x');return base+new String(rest);
    }
    public static void main(String[] args)throws Exception{
        String[] expected={A,B};
        expect(Arrays.equals(expected,read(A+"\n"+B)));
        expect(Arrays.equals(expected,read(A+"\r\n"+B+"\r\n")));
        expect(Arrays.equals(expected,read(A+"\n"+A+"\r\n"+B)));
        expect(Arrays.equals(bytes(A+"\n"+B+"\n"),BookmarkExchange.encode(new String[]{A,A,B})));
        String[] imported=BookmarkExchange.decode(new ByteArrayInputStream(bytes(A+"\n"+B)){
            public int read(byte[] b,int off,int len){return super.read(b,off,1);}
            public void close(){throw new AssertionError("caller owns close");}
        });
        expect(Arrays.equals(expected,imported));
        reject(()->BookmarkExchange.decode(null));
        reject(()->BookmarkExchange.encode(null));
        reject(()->BookmarkExchange.encode(new String[0]));
        reject(()->BookmarkExchange.encode(new String[]{A,null}));
        reject(()->read(""));
        reject(()->read(A+"\n\n"));
        reject(()->read(A+"\r"));
        reject(()->read("\ufeff"+A));
        reject(()->read(A+"\r"+B));
        reject(()->BookmarkExchange.decode(new ByteArrayInputStream(new byte[]{(byte)0xc0,(byte)0xaf})));
        for(String invalid:new String[]{"","http://example.org/","example.org","search: words","query text",
            "https://u:p@example.org/","https://example.org:443/","https://EXAMPLE.ORG/","https://127.0.0.1/",
            "https://host.local/",A+"#frag",A+"a/../b",A+"%2E%2e",A+"%00",A+"%0a",A+"%GG",
            A+"é",A+"\\backslash",A+" ",A+"\0"," "+A,"javascript:void(0)","file:///tmp/path",
            "<a href='https://example.org/'>link</a>",pad(A,2049)}){
            reject(()->read(B+"\n"+invalid+"\n"));
            reject(()->BookmarkExchange.encode(new String[]{B,invalid}));
        }
        String[] full=new String[64];StringBuilder windows=new StringBuilder();
        for(int i=0;i<64;i++){
            full[i]=pad(A+i+"/",2048);
            windows.append(full[i]).append("\r\n");
        }
        expect(bytes(windows.toString()).length==131200);
        expect(Arrays.equals(full,read(windows.toString())));
        byte[] export=BookmarkExchange.encode(full);
        expect(export.length==64*2049);
        expect(Arrays.equals(full,BookmarkExchange.decode(new ByteArrayInputStream(export))));
        DocumentExport.Snapshot snapshot=DocumentExport.bookmarks(export);
        ByteArrayOutputStream written=new ByteArrayOutputStream();
        snapshot.write(written,new java.util.concurrent.atomic.AtomicBoolean());
        snapshot.verify(new ByteArrayInputStream(written.toByteArray()));
        expect(Arrays.equals(written.toByteArray(),export));
        String[] overflow=new String[65];Arrays.fill(overflow,A);
        reject(()->BookmarkExchange.encode(overflow));
        reject(()->read(String.join("\n",overflow)));
        ByteArrayInputStream tooLong=new ByteArrayInputStream(new byte[131222]);
        reject(()->BookmarkExchange.decode(tooLong));
        expect(tooLong.available()==21);
        reject(()->BookmarkExchange.decode(new InputStream(){
            public int read(){return -1;}
            public int read(byte[] buf,int start,int len){return 0;}
        }));
        reject(()->BookmarkExchange.decode(new InputStream(){
            public int read()throws IOException{throw new IOException(B);}
        }));
        reject(()->BookmarkExchange.decode(new InputStream(){
            public int read(){throw new SecurityException(B);}
        }));
        Thread.currentThread().interrupt();
        try{reject(()->read(A));expect(Thread.currentThread().isInterrupted());}
        finally{Thread.interrupted();}
        System.out.println("PASS "+checks+" bounded bookmark interchange checks (host only, no network)");
    }
}
