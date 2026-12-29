package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.util.List;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Synthetic JNI exchange. Revalidate raw URLs on every list and insert only the explicit test choice. */
public final class GalleryJNI extends RetainedWorker {
    static final int[] OPS={1,15,14,2,15,14,14,2,15,14,2,15,14,5};
    static final long BASE=1L<<33;
    static final String PAGE="https://example.org/content.html";
    static final String[] SRC={"https://other.example.org/a","/b","c.png","/dddd.png"};
    static final int[] PALETTE={PngQA.WHITE,PngQA.RED,PngQA.GREEN,0x6432adff};
    final int q;
    final byte[] html;
    final byte[][] pngs=new byte[4][];
    int step,selected;
    ByteBuffer buf;
    ImageChoices accepted;
    long oldTicket;

    GalleryJNI(int scale)throws Exception{
        q=scale;
        String doc="<!doctype html><style>body{margin:0}img{display:block}</style>";
        for(String src:SRC)doc+="<img width='32' height='32' src='"+src+"'>";
        html=doc.getBytes(UTF_8);
        for(int i=1;i<4;i++)pngs[i]=PngQA.png(16,16,false,PALETTE[i],1,false,false);
    }
    void check(boolean ok){if(!ok)throw new AssertionError("q="+q+" step="+step);}
    @Override byte[] next(long[] h){
        h[0]=1;h[1]=OPS[step];h[2]=77;h[3]=BASE+step+1;
        byte[] data=PngQA.EMPTY;
        if(step==0){h[4]=100;h[5]=128;h[6]=q;data=html;}
        if(OPS[step]==14){
            h[6]=step==5?oldTicket:BASE+step;
            if(step!=12){
                h[4]=accepted.slot;
                if(step!=5)h[6]=accepted.ticket;
                data=pngs[selected];
            }
        }
        h[8]=data.length;
        return data;
    }
    @Override ByteBuffer reserve(int n){
        check(buf==null&&n>0&&n<500000);
        return buf=ByteBuffer.allocateDirect(n);
    }
    @Override void complete(long g,long seq,int rc,int[] meta){
        check(g==77&&seq==BASE+step+1);
        if(OPS[step]==15){
            check(meta.length==4&&buf.capacity()==rc);
            byte[] bytes=new byte[rc];
            buf.get(bytes);
            List<ImageChoices> list=ImageChoices.review(PAGE,html,true,TrackerBlocker.ENABLED,g,seq,bytes,meta);
            if(step==11)check(list.isEmpty());
            else{
                selected=step==1?2:step==4?3:1;
                check(list.size()==(step==1?3:step==4?2:1));
                accepted=list.get(step==8?0:1);
                check(accepted.slot==(step==8?2:3));
                check(accepted.target.url.toString().equals("https://example.org/"+(selected==2?"c.png":SRC[selected].substring(1))));
                if(step==1)oldTicket=accepted.ticket;
            }
        }else if(OPS[step]==2){
            int w=100*q/4;
            check(rc==w*128*q&&meta[2]==w&&meta[3]==128*q/4);
            for(int i=1;i<4;i++){
                int actual=buf.getInt(((i*32+16)*q/4*w+16*q/4)*4);
                boolean filled=i==2||(i==3&&step>=7)||step==10;
                check((actual==PALETTE[i])==filled);
            }
        }else check(meta==null&&buf==null&&rc==(step==5?-2:0));
        step++;buf=null;
    }
    public static void main(String[] args)throws Exception{
        for(int q:new int[]{4,11,12}){
            GalleryJNI test=new GalleryJNI(q);
            test.check(test.runSession()==0&&test.step==OPS.length);
            System.out.println("PASS host -Xcheck:jni gallery q="+q+" replies="+test.step+" repeated validation, stale same-slot ticket, three colors, cancel");
        }
    }
}
