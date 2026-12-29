package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

/** Offline host JNI. Feed synthetic PNG bytes directly, never request a resource. */
public final class ImageQA extends RetainedWorker {
    static final int W=192,H=160,SCROLL=64;
    static final String PATH="/fixtures/cell.png";
    static final String IMG="<img width='64' height='48' src='"+PATH+"'>";
    static final byte[] EMPTY=new byte[0];
    static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static final class Step {
        final int op,gen,badField,y,rc;
        final byte[] input,reply;
        final String label;
        Step(int op,int gen,int badField,int y,int rc,byte[] input,byte[] reply,String label){
            this.op=op;this.gen=gen;this.badField=badField;this.y=y;this.rc=rc;
            this.input=input;this.reply=reply;this.label=label;
        }
    }
    final int q,pw,ph,size;
    final ArrayList<Step> steps=new ArrayList<>();
    int gen=10,sent,done,matched,missed,invalid,stale,attached,paints;
    ByteBuffer out;
    byte[] before,after;
    void request(int op,int id,int badField,int code,byte[] input,String label){
        steps.add(new Step(op,id,badField,0,code,input,EMPTY,label));
    }
    void open(String body){
        String doc="<!doctype html><style>body{margin:0;background:white}img{display:block}</style>"+
            "<body><div style='height:80px'></div>"+body+
            "<div style='height:16px;background:#ff0000'></div><div style='height:240px'></div></body>";
        request(1,++gen,0,0,utf(doc),"open");
    }
    void ref(String path){
        byte[] bytes=utf(path);
        steps.add(new Step(9,gen,0,0,bytes.length,EMPTY,bytes,"ref"));
    }
    void attach(byte[] png,int code){request(10,gen,0,code,png,"attach");}
    void paint(int y,String name){steps.add(new Step(2,gen,0,y,size,EMPTY,EMPTY,name));}
    void rejected(String body){
        open(body);
        request(9,gen,0,0,EMPTY,body.substring(0,Math.min(90,body.length())));
    }
    ImageQA(int scale)throws Exception{
        q=scale;pw=W*q/4;ph=H*q/4;size=pw*ph*4;
        byte[] edge=PngQA.png(78,52,false,PngQA.GREEN,1,false,true);
        byte[] other=PngQA.png(32,32,false,PngQA.RED,1,false,false);
        check(edge.length==12288,"fixture size");
        request(9,gen,0,-2,EMPTY,"no document");
        open(IMG);
        paint(0,"before");
        attach(edge,-1); // Discovery is required.
        request(9,gen-1,0,-2,EMPTY,"old ref");
        request(9,gen,0,-1,new byte[]{1},"trailing bytes");
        for(int i=4;i<=7;i++)request(9,gen,i,-1,EMPTY,"bad ref fields");
        ref(PATH);
        request(10,gen-1,0,-2,edge,"stale delivery");
        for(int i=4;i<=7;i++)request(10,gen,i,-1,edge,"bad attach fields");
        attach(EMPTY,-1);
        attach(Arrays.copyOf(edge,12289),-1);
        attach(Arrays.copyOf(edge,edge.length-12),-1);
        byte[] bad=edge.clone();bad[bad.length-13]^=1;
        attach(bad,-1);
        attach(PngQA.png(129,128,false,PngQA.RED,1,false,false),-1);
        attach(PngQA.png(513,8,false,PngQA.RED,1,false,false),-1);
        paint(0,"unchanged");
        attach(edge,0);
        paint(0,"after");
        request(9,gen,0,0,EMPTY,"already attached");
        attach(other,-1);
        paint(SCROLL,"scroll");
        paint(0,"return");
        int attachedGen=gen;
        open(IMG);
        request(10,attachedGen,0,-2,edge,"replaced document");
        paint(0,"unchanged");
        ref(PATH);
        request(4,++gen,0,0,EMPTY,"reset");
        request(10,gen-1,0,-2,other,"reset stale");
        open(IMG);
        attach(edge,-1); // A fresh OPEN never inherits an outstanding request.
        ref(PATH);
        attach(other,0);
        paint(0,"replacement");
        for(String body:new String[]{
                IMG.replace(" width='64'",""),IMG.replace(" height='48'",""),
                "<img style='width:64px;height:48px' src='/a.png'>",
                IMG.replace("64","64%"),IMG.replace("48","auto"),
                IMG.replace("64","3"),IMG.replace("<img","<img style='width:32px'"),
                IMG.replace("<img","<img hidden"),IMG.replace("<img","<img srcset='/a.png 1x'"),
                IMG.replace("<img","<img src='/other.png'"),
                "<base href='/changed/'>"+IMG,"<picture>"+IMG+"</picture>",
                "<a href='/'>"+IMG+"</a>",IMG+"<meta http-equiv='refresh' content='1'>",
                IMG+"<meta HTTP-EQUIV='Content-Security-Policy' content='img-src none'>",
                IMG+PngQA.img(PngQA.b64(other)),IMG.replace(PATH,"//example.org/a.png"),
                IMG.replace(PATH,"http://example.org/a.png")})rejected(body);
        attach(other,-1);
        open(IMG.replace(PATH,"/a&amp;b.png"));
        ref("/a&b.png");
        open(IMG+IMG.replace(PATH,"/second.png"));
        ref(PATH);
        request(3,gen,0,0,EMPTY,"close");
        request(10,gen,0,-2,edge,"after close");
        request(5,gen,0,0,EMPTY,"stop");
    }
    void check(boolean ok,String why){
        if(!ok)throw new AssertionError("q="+q+" step="+sent+(sent>0?" "+steps.get(sent-1).label:"")+" "+why);
    }
    @Override byte[] next(long[] fields){
        check(sent==done&&sent<steps.size(),"unexpected next");
        Step s=steps.get(sent++);
        fields[0]=1;fields[1]=s.op;fields[2]=s.gen;fields[3]=sent;fields[7]=s.y;fields[8]=s.input.length;
        if(s.op==1){fields[4]=W;fields[5]=H;fields[6]=q;}
        if(s.badField!=0)fields[s.badField]=1;
        return s.input;
    }
    @Override ByteBuffer reserve(int n){
        Step s=steps.get(sent-1);
        check(n>0&&n==s.rc&&out==null,"unexpected reserve "+n);
        check(s.op==2||(s.op==9&&n<=2048),"unexpected payload type");
        return out=ByteBuffer.allocateDirect(n);
    }
    int pixel(int x,int y){return out.getInt(((y*q/4)*pw+x*q/4)*4);}
    @Override void complete(long generation,long sequence,int status,int[] meta){
        Step s=steps.get(sent-1);
        check(generation==s.gen&&sequence==sent&&++done==sent,"wrong reply owner");
        check(status==s.rc,"expected "+s.rc+" got "+status);
        if(status<=0){
            check(meta==null&&out==null,"unexpected output");
            if(status==-2)stale++;
            if(status==-1)invalid++;
            if(status==0&&s.op==9)missed++;
            if(status==0&&s.op==10)attached++;
            return;
        }
        byte[] bytes=new byte[status];out.get(bytes);
        if(s.op==9){
            check(Arrays.equals(meta,new int[4])&&Arrays.equals(bytes,s.reply),"literal reference or metadata mismatch");
            matched++;
        }else{
            check(Arrays.equals(meta,new int[]{384,s.y,pw,ph}),"geometry changed "+Arrays.toString(meta));
            check(pixel(16,136-s.y)==PngQA.RED&&pixel(80,96-s.y)==PngQA.WHITE,"sibling or clipping changed");
            int ink=pixel(32,104-s.y);
            switch(s.label){
            case "before":check(ink!=PngQA.GREEN,"unexpected initial ink");before=bytes;break;
            case "unchanged":check(Arrays.equals(before,bytes),"retained placeholder changed");break;
            case "after":check(!Arrays.equals(before,bytes)&&ink==PngQA.GREEN,"image did not replace placeholder");after=bytes;break;
            case "scroll":check(ink==PngQA.GREEN,"image lost at offset");break;
            case "return":check(Arrays.equals(after,bytes),"scroll return not exact");break;
            case "replacement":check(ink==PngQA.RED,"previous image retained");break;
            default:throw new AssertionError("unknown frame");
            }
            paints++;
        }
        out=null;
    }
    public static void main(String[] args)throws Exception{
        for(int q:new int[]{4,10,12}){
            ImageQA a=new ImageQA(q);
            int rc=a.runSession();
            a.check(rc==0&&a.done==a.steps.size(),"session incomplete rc="+rc);
            System.out.println("PASS host retained JNI image DPR="+q/4.0+" paints="+a.paints+" refs="+a.matched+
                " attached="+a.attached+" miss="+a.missed+" invalid="+a.invalid+" stale="+a.stale+" replies="+a.done);
        }
    }
}
