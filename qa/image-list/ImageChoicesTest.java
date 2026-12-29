package io.meek.bloodreader;

import java.nio.file.*;
import java.nio.ByteBuffer;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class ImageChoicesTest {
    private static int checks;
    private static void check(boolean v){if(!v)throw new AssertionError("check "+checks); checks++;}
    private static final String PAGE="https://example.org/a/index.html";
    private static List<ImageChoices> parse(byte[] doc,byte[] bytes,int... sizes){
        return ImageChoices.review(PAGE,doc,true,TrackerBlocker.ENABLED,4,11,bytes,sizes);
    }
    public static void main(String[] args)throws Exception{
        ByteBuffer wire=ByteBuffer.wrap(Files.readAllBytes(Paths.get(args[0])));
        int[] lengths=new int[4];
        for(int i=0;i<4;i++)lengths[i]=wire.getInt();
        byte[] packed=new byte[Arrays.stream(lengths).sum()];
        wire.get(packed);
        check(wire.get()==10);
        byte[] doc=new byte[wire.remaining()];
        wire.get(doc);
        List<ImageChoices> choices=parse(doc,packed,lengths);
        check(choices.size()==3);
        int i=0;
        for(String suffix:new String[]{"/first.png","/a/second.png","/fourth.png"}){
            ImageChoices item=choices.get(i++);
            check(item.slot==i+1 && item.ticket==11 && item.generation==4);
            check(item.target.url.toASCIIString().equals("https://example.org"+suffix));
        }
        check(ImageChoices.review(PAGE,doc,false,0,4,11,packed,lengths).isEmpty());
        check(ImageChoices.review(PAGE,doc,true,0,4,0,packed,lengths).isEmpty());
        check(ImageChoices.review("https://doubleclick.net/",doc,true,TrackerBlocker.ENABLED,4,11,packed,lengths).isEmpty());
        check(parse(("<meta http-equiv='content-security-policy'>"+new String(doc,UTF_8)).getBytes(UTF_8),packed,lengths).isEmpty());
        check(parse(doc,"/mistarget.png".getBytes(UTF_8),14,0,0,0).isEmpty());
        check(parse(doc,new byte[2049],2049,0,0,0).isEmpty());
        byte[] one="/first.png".getBytes(UTF_8);
        check(parse(doc,one,one.length,0,0,0).size()==1);
        for(int[] wrong:new int[][]{{0,10,0,0},{10,0,0,1},{9,0,0,0},{10,-1,1,0},{10,0,0},{10,0,0,0,0},{10,Integer.MAX_VALUE,0,0}})
            check(parse(doc,one,wrong).isEmpty());
        check(parse(doc,"/first.png/first.png".getBytes(UTF_8),10,10,0,0).isEmpty());
        System.out.println("PASS "+checks+" choice checks including actual host reply to Java guards. Slots 2,3,4 survive filtering slot 1.");
    }
}
