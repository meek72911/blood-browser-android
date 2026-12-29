package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

/** Exercise the production host JNI command loop. No Android or network access. */
public final class HitQA extends RetainedWorker {
    private static final int W=280, H=160, SCROLL=240;
    private static final String A="/top?fixture=alpha", B="/bottom?fixture=beta";
    private static final String REPLACEMENT="/third?q=\u092a\u0941\u0923\u0947";
    private static final byte[] EMPTY=new byte[0];

    // Two 32 CSS px rows separated by 208 CSS px. Each starts 20 px from the left.
    // At scroll 0 and 240 the point (32,32) is in a different text run.
    static byte[] page(String path) {
        String doc="<!doctype html><meta charset='utf-8'><style>"+
            "body{margin:0;background:white;color:black;font-size:22px;line-height:32px}"+
            "a{color:black;text-decoration:none}.row{height:32px;padding-left:20px}</style>"+
            "<body><div style='height:16px'></div><div class='row'><a href='"+path+
            "'>Alpha link</a></div><div style='height:208px'></div>"+
            "<div class='row'><a href='"+B+"'><b>Bravo link</b></a></div>"+
            "<div style='height:184px'></div></body>";
        return doc.getBytes(StandardCharsets.UTF_8);
    }

    static class Request {
        final int op,gen,x,y,q,scroll,status;
        final byte[] input,reply;
        Request(int op,int gen,int x,int y,int q,int scroll,int status,byte[] input,byte[] reply){
            this.op=op;this.gen=gen;this.x=x;this.y=y;this.q=q;this.scroll=scroll;
            this.status=status;this.input=input;this.reply=reply;
        }
    }
    final ArrayList<Request> requests=new ArrayList<>();
    int sent,completed,hits,misses,invalid,stale,paints;
    final int q;
    ByteBuffer out;
    void open(int generation,String path){
        requests.add(new Request(1,generation,W,H,q,0,0,page(path),EMPTY));
    }
    void paint(int generation,int scroll){
        requests.add(new Request(2,generation,0,0,0,scroll,(W*q/4)*(H*q/4)*4,EMPTY,EMPTY));
    }
    void signal(int op,int gen){
        requests.add(new Request(op,gen,0,0,0,0,0,EMPTY,EMPTY));
    }
    void hit(int gen,int x,int y,int scroll,String href,int status){
        byte[] bytes=href==null?EMPTY:href.getBytes(StandardCharsets.UTF_8);
        requests.add(new Request(6,gen,x,y,0,scroll,href==null?status:bytes.length,EMPTY,bytes));
    }
    HitQA(int q){
        this.q=q;
        open(10,A);
        paint(10,0);
        hit(10,32,32,0,A,0);
        hit(10,0,0,0,null,0);
        hit(10,260,32,0,null,0);
        hit(10,32,118,0,null,0);
        hit(10,W,32,0,null,-1);
        hit(10,32,H,0,null,-1);
        hit(10,32,32,16384,null,-1);
        hit(9,32,32,0,null,-2);
        hit(0,32,32,0,null,-2);
        hit(10,32,32,0,A,0);
        paint(10,SCROLL);
        hit(10,32,32,SCROLL,B,0);
        hit(10,32,92,SCROLL,null,0);
        hit(10,260,32,SCROLL,null,0);
        paint(10,0);
        hit(10,32,32,0,A,0);
        signal(3,10);
        hit(10,32,32,0,null,-2);
        open(11,REPLACEMENT);
        paint(11,0);
        hit(10,32,32,0,null,-2);
        hit(11,32,32,0,REPLACEMENT,0);
        signal(4,12);
        hit(11,32,32,0,null,-2);
        char[] chars=new char[2048];
        Arrays.fill(chars,'a');
        chars[0]='/';
        String edge=new String(chars);
        open(13,edge);
        paint(13,0);
        hit(13,32,32,0,edge,0);
        open(14,edge+"b");
        paint(14,0);
        hit(14,32,32,0,null,0);
        open(15,"");
        paint(15,0);
        hit(15,32,32,0,null,0);
        // Ampersand resolves once in the DOM. The worker must not URL-decode it.
        open(16,"/query?x=a&amp;y=%26");
        paint(16,0);
        hit(16,32,32,0,"/query?x=a&y=%26",0);
        // Nonempty payload or a scale field is invalid on a HIT.
        requests.add(new Request(6,16,32,32,0,0,-1,new byte[]{1},EMPTY));
        requests.add(new Request(6,16,32,32,4,0,-1,EMPTY,EMPTY));
        hit(16,32,32,0,"/query?x=a&y=%26",0);
        // Fixture injects pointer-events:none into the anchor. Its ink remains visible.
        open(17,"/disabled' style='pointer-events:none");
        paint(17,0);
        hit(17,32,32,0,null,0);
        signal(5,17);
    }
    void require(boolean ok,String failure){
        if(!ok)throw new AssertionError("q="+q+" request="+sent+" "+failure);
    }
    @Override byte[] next(long[] fields){
        require(sent==completed&&sent<requests.size(),"unexpected next");
        Request r=requests.get(sent++);
        fields[0]=1;fields[1]=r.op;fields[2]=r.gen;fields[3]=sent;
        fields[4]=r.x;fields[5]=r.y;fields[6]=r.q;fields[7]=r.scroll;fields[8]=r.input.length;
        return r.input;
    }
    @Override ByteBuffer reserve(int bytes){
        Request r=requests.get(sent-1);
        require(out==null&&bytes>0&&r.status==bytes,"unexpected reserve size "+bytes);
        require(r.op==2||(r.op==6&&bytes<=2048),"unexpected payload");
        out=ByteBuffer.allocateDirect(bytes);
        return out;
    }
    @Override void complete(long generation,long sequence,int status,int[] meta){
        Request r=requests.get(sent-1);
        require(generation==r.gen&&sequence==sent&&++completed==sent,"generation or sequence");
        require(status==r.status,"expected "+r.status+" actual "+status);
        if(status<=0){
            require(out==null&&meta==null,"metadata or bytes on miss/error");
            if(r.op==6){
                if(status==0)misses++;
                if(status==-1)invalid++;
                if(status==-2)stale++;
            }
            return;
        }
        require(out!=null&&out.capacity()==status,"reply length");
        if(r.op==6){
            require(Arrays.equals(meta,new int[4]),"nonzero HIT metadata");
            byte[] received=new byte[status];out.get(received);
            require(Arrays.equals(received,r.reply),"raw href differs");
            hits++;
        }else{
            int pw=W*q/4;
            require(meta!=null&&meta.length==4&&meta[0]>=SCROLL+H&&meta[1]==r.scroll&&
                    meta[2]==pw&&meta[3]==H*q/4,"paint metadata");
            int ink=0;
            for(int y=16*q/4;y<48*q/4;y++)
                for(int x=20*q/4;x<60*q/4;x++)
                    if((out.get((y*pw+x)*4)&255)<192)ink++;
            require(ink>10,"anchor text not painted within expected box");
            paints++;
        }
        out=null;
    }
    public static void main(String[] args){
        for(int q:new int[]{4,10,12}){
            HitQA owner=new HitQA(q);
            int rc=owner.runSession();
            owner.require(rc==0&&owner.completed==owner.requests.size(),"session incomplete rc="+rc);
            System.out.println("PASS host retained JNI DPR="+q/4.0+" paints="+owner.paints+
                 " href="+owner.hits+" miss="+owner.misses+" invalid="+owner.invalid+
                 " stale="+owner.stale+" replies="+owner.completed);
        }
    }
}
