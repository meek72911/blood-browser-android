package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

public final class HistoryExportTest {
    private static int checks;
    private static void check(boolean x){if(!x)throw new AssertionError("check "+checks);checks++;}
    private static void add(BrowserState b,String tail){
        check(b.navigateNetwork("https://"+tail,new byte[]{1}));
    }
    private static String preview(BrowserState b){return HistoryExport.preview(b,false);}
    public static void main(String[] args)throws Exception{
        BrowserState b=new BrowserState();
        check(preview(b).isEmpty());
        add(b,"example.org/account/opaque");
        add(b,"query.example.org/?q=fixture");
        add(b,"query.example.org/?");
        add(b,"example.org/other");
        String twice="https://example.org/\nhttps://example.org/\n";
        check(twice.equals(preview(b)));
        check(HistoryExport.preview(b,true).isEmpty());
        check(b.navigateNetwork("https://deny.example.org/",new byte[]{1},true));
        check(preview(b).isEmpty());
        add(b,"forward.example.org/");
        check(b.move(-1)&&twice.equals(preview(b)));
        check(b.newTab()&&preview(b).isEmpty());
        add(b,"second.example.org/");
        check("https://second.example.org/\n".equals(preview(b)));
        check(b.select(0)&&twice.equals(preview(b)));
        BrowserState.Entry e=b.active().history.get(1);
        e.noStore=true;check(preview(b).equals("https://example.org/\n"));e.noStore=false;
        for(String bad:new String[]{null,"http://example.org/","https://user@example.org/","https://example.org/#test"}){
            e.url=bad;check(preview(b).equals("https://example.org/\n"));
        }
        String host=new String(new char[63]).replace('\0','a');
        host=host+"."+host+"."+host+"."+host.substring(0,61);
        for(int i=0;i<36;i++)add(b,host+"/"+i);
        String text=preview(b);
        check(text.length()==32*263);
        DocumentExport.Snapshot snapshot=DocumentExport.history(text);
        check(snapshot.filename.equals("blood-tab-history.txt"));
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        snapshot.write(bytes,new AtomicBoolean());
        check(text.equals(new String(bytes.toByteArray(),StandardCharsets.UTF_8)));
        snapshot.verify(new ByteArrayInputStream(bytes.toByteArray()));
        bytes.write(0);
        try{snapshot.verify(new ByteArrayInputStream(bytes.toByteArray()));check(false);}catch(IOException ok){checks++;}
        try{DocumentExport.history(text+"x");check(false);}catch(IOException ok){checks++;}
        check(b.active().history.add(e)&&preview(b).isEmpty());
        System.out.println(checks+" history export assertions passed");
    }
}
