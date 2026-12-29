package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Confirm the unchanged JNI bridge carries high ticket bits, four distinct lengths
 * and the selected original slot through real browser URL admission. Offline only. */
public final class ReviewJNI extends RetainedWorker {
    static final long BASE=1L<<33;
    static final String URL="https://example.org/page";
    static final String[] SOURCES={"https://other.example.org/a","/b","c.png","/dddd.png"};
    static final int[] OPS={1,13,14,14,13,14,14,2,13,5};
    final byte[] html,image;
    final int q;
    int index;
    ByteBuffer buf;
    ImageChoices approved;

    ReviewJNI(int scale)throws Exception {
        q=scale;
        String doc="<!doctype html><style>body{margin:0}img{display:block}</style>";
        for(String src:SOURCES)doc+="<img width='32' height='32' src='"+src+"'>";
        html=doc.getBytes(UTF_8);
        image=PngQA.png(8,8,false,PngQA.GREEN,1,false,false);
    }
    void check(boolean ok){
        if(!ok)throw new AssertionError("q="+q+" index="+index);
    }
    @Override byte[] next(long[] h){
        h[0]=1;h[1]=OPS[index];h[2]=77;h[3]=BASE+index+1;
        byte[] data=PngQA.EMPTY;
        if(index==0){h[4]=100;h[5]=128;h[6]=q;data=html;}
        if(OPS[index]==14){
            h[6]=approved.ticket;
            if(index!=2){h[4]=approved.slot;data=image;}
            if(index==5)h[6]&=0xffffffffL;
        }
        h[8]=data.length;
        return data;
    }
    @Override ByteBuffer reserve(int n){
        check(buf==null&&n>0&&n<500000);
        return buf=ByteBuffer.allocateDirect(n);
    }
    @Override void complete(long g,long seq,int rc,int[] meta){
        check(g==77&&seq==BASE+index+1);
        if(index==1||index==4){
            check(meta.length==4&&buf.capacity()==rc);
            for(int i=0;i<4;i++)check(meta[i]==SOURCES[i].length());
            byte[] bytes=new byte[rc];
            buf.get(bytes);
            List<ImageChoices> list=ImageChoices.review(URL,html,true,TrackerBlocker.ENABLED,g,seq,bytes,meta);
            check(list.size()==3);
            approved=list.get(1);
            check(approved.slot==3&&approved.ticket==seq&&approved.target.url.toString().equals("https://example.org/c.png"));
        }else if(index==7){
            int w=100*q/4;
            check(rc==w*128*q&&meta[2]==w&&meta[3]==128*q/4);
            for(int i=0;i<4;i++)check((buf.getInt(((i*32+16)*q/4*w+16*q/4)*4)==PngQA.GREEN)==(i==2));
        }else{
            check(meta==null&&buf==null);
            check(rc==((index==3||index==5)?-2:0));
        }
        index++;
        buf=null;
    }
    public static void main(String[] args)throws Exception{
        for(int q:new int[]{4,11,12}){
            ReviewJNI test=new ReviewJNI(q);
            test.check(test.runSession()==0&&test.index==OPS.length);
            System.out.println("PASS host -Xcheck:jni review q="+q+" replies="+test.index+" cancel, stale, truncated ticket, slot 3 filtered and painted");
        }
    }
}
