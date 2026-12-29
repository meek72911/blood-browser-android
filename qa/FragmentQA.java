package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

/** Independent host JNI fragment and paint check. No Android or network access. */
public final class FragmentQA extends RetainedWorker {
    private static final int W=280,H=160,PAGE=640,END=PAGE-H;
    private static final String UNICODE="\u092a\u0941\u0923\u0947";
    private static final byte[] EMPTY=new byte[0];
    static byte[] utf(String text){return text.getBytes(StandardCharsets.UTF_8);}
    // Each row is 32 CSS px tall. Mark the selected block and bottom row in red.
    static byte[] page(String edge){
        return utf("<!doctype html><meta charset='utf-8'><style>"+
            "body{margin:0;background:white}div,a{display:block;height:32px}.marker{background:#ff0000}</style>"+
            "<body><div id='start'></div><a name='chapter'>Earlier name</a>"+
            "<a name='legacy'>Legacy</a><div hidden id='double' style='display:none'></div>"+
            "<div id='double'></div><div id='"+UNICODE+"'></div>"+
            "<div id='a%20b'></div><div name='ignored'></div>"+
            "<div id='"+edge+"'></div><div id='a&amp;b'></div>"+
            "<div id='chapter' class='marker'></div><div id='chapter'></div>"+
            "<div style='height:256px'></div><div id='end' class='marker'></div></body>");
    }
    static final class Request {
        final int op,gen,rc,y,column;
        final byte[] input;
        Request(int op,int gen,int rc,int y,byte[] input,int column){
            this.op=op;this.gen=gen;this.rc=rc;this.y=y;this.input=input;this.column=column;
        }
    }
    final ArrayList<Request> steps=new ArrayList<>();
    final int q;
    int sent,done,found,miss,stale,invalid,paints;
    ByteBuffer out;
    void control(int op,int gen){steps.add(new Request(op,gen,0,0,EMPTY,0));}
    void paint(int gen,int y){steps.add(new Request(2,gen,(W*q/4)*(H*q/4)*4,y,EMPTY,0));}
    void offset(int gen,String id,int y){steps.add(new Request(7,gen,4,y,utf(id),0));}
    void rejected(int gen,String id,int status){steps.add(new Request(7,gen,status,0,utf(id),0));}
    FragmentQA(int q){
        this.q=q;
        char[] key=new char[509];
        Arrays.fill(key,'x');
        String edge=new String(key)+"\u092a"; // 512 bytes in UTF-8.
        rejected(9,"chapter",-2);
        steps.add(new Request(1,10,0,0,page(edge),0));
        offset(10,"start",0);
        offset(10,"legacy",64);
        offset(10,"chapter",288); // First ID wins over earlier name and later ID.
        paint(10,288);
        offset(10,"end",END);
        paint(10,END);
        offset(10,UNICODE,128);
        offset(10,"a%20b",160); // Already decoded once by caller.
        offset(10,"a&b",256);
        offset(10,edge,224);
        for(String absent:new String[]{"Chapter","double","ignored","missing","a b","a&amp;b","#start"})
            rejected(10,absent,0);
        for(String bad:new String[]{"",edge+"x","a\0b"})rejected(10,bad,-1);
        for(byte[] malformed:new byte[][]{{(byte)0xc0,(byte)0x80},{(byte)0xe2,(byte)0x82},
                {(byte)0xed,(byte)0xa0,(byte)0x80},{(byte)0xf4,(byte)0x90,(byte)0x80,(byte)0x80}})
            steps.add(new Request(7,10,-1,0,malformed,0));
        for(int i=4;i<=7;i++)steps.add(new Request(7,10,-1,0,utf("chapter"),i));
        rejected(0,"chapter",-2);
        rejected(11,"chapter",-2);
        offset(10,"chapter",288);
        paint(10,288);
        control(3,10);
        rejected(10,"chapter",-2);
        steps.add(new Request(1,11,0,0,page("new"),0));
        rejected(10,"chapter",-2);
        rejected(11,edge,0);
        offset(11,"new",224);
        control(4,12);
        rejected(11,"new",-2);
        control(5,12);
    }
    void check(boolean ok,String why){
        if(!ok)throw new AssertionError("q="+q+" request="+sent+" "+why);
    }
    @Override byte[] next(long[] fields){
        check(sent==done&&sent<steps.size(),"unexpected next");
        Request r=steps.get(sent++);
        fields[0]=1;fields[1]=r.op;fields[2]=r.gen;fields[3]=sent;fields[8]=r.input.length;
        if(r.op==1){fields[4]=W;fields[5]=H;fields[6]=q;}
        if(r.op==2)fields[7]=r.y;
        if(r.column!=0)fields[r.column]=1;
        return r.input;
    }
    @Override ByteBuffer reserve(int bytes){
        Request r=steps.get(sent-1);
        check(out==null&&r.rc==bytes&&bytes>0,"unexpected allocation "+bytes);
        return out=ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
    @Override void complete(long generation,long sequence,int status,int[] meta){
        Request r=steps.get(sent-1);
        check(generation==r.gen&&sequence==sent&&++done==sent,"generation or sequence");
        check(status==r.rc,"expected status "+r.rc+" got "+status);
        if(status<=0){
            check(out==null&&meta==null,"payload on control or rejected command");
            if(r.op==7){
                if(status==0)miss++;
                if(status==-1)invalid++;
                if(status==-2)stale++;
            }
            return;
        }
        check(out!=null&&out.capacity()==status,"output length");
        if(r.op==7){
            check(Arrays.equals(meta,new int[4]),"fragment metadata");
            check(out.getInt(0)==r.y,"expected y="+r.y+" got "+out.getInt(0));
            found++;
        }else{
            int pw=W*q/4,ph=H*q/4;
            check(Arrays.equals(meta,new int[]{PAGE,r.y,pw,ph}),"paint metadata "+Arrays.toString(meta));
            int marker=(r.y==END?H-16:16)*q/4;
            check(out.getInt((marker*pw+pw/2)*4)==0xff0000ff,"red marker position");
            check(out.getInt(((ph/2)*pw+pw/2)*4)==0xffffffff,"white gap position");
            paints++;
        }
        out=null;
    }
    public static void main(String[] args){
        for(int q:new int[]{4,10,12}){
            FragmentQA a=new FragmentQA(q);
            int result=a.runSession();
            a.check(result==0&&a.done==a.steps.size(),"session incomplete rc="+result);
            System.out.println("PASS host retained JNI fragment DPR="+q/4.0+" paints="+a.paints+
                    " offsets="+a.found+" miss="+a.miss+" invalid="+a.invalid+" stale="+a.stale+
                    " replies="+a.done);
        }
    }
}
