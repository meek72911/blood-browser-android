package io.meek.bloodreader;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** Host JNI regression for one bounded inline PNG. No files, network, Android or image libraries. */
public final class PngQA extends RetainedWorker {
    static final int W=128,H=112,RED=0xff0000ff,GREEN=0x00ff00ff,WHITE=0xffffffff;
    static final String PREFIX="data:image/png;base64,";
    static final byte[] EMPTY=new byte[0];

    static void chunk(DataOutputStream dest,String kind,byte[] data)throws IOException{
        byte[] tag=kind.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc=new CRC32();crc.update(tag);crc.update(data);
        dest.writeInt(data.length);dest.write(tag);dest.write(data);dest.writeInt((int)crc.getValue());
    }
    // Coordinates in the four-quadrant image are unambiguous well away from resampling edges.
    static byte[] png(int w,int h,boolean alpha,int solid,int pieces,boolean metadata,boolean stored)throws IOException{
        ByteArrayOutputStream result=new ByteArrayOutputStream(),packed=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(result);
        out.writeLong(0x89504e470d0a1a0aL);
        byte[] ihdr=ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte)8).put((byte)(alpha?6:2)).array();
        chunk(out,"IHDR",ihdr);
        if(metadata)chunk(out,"tEXt",new byte[]{'a',0,'b'});
        Deflater deflater=new Deflater(stored?0:6);
        try(DeflaterOutputStream z=new DeflaterOutputStream(packed,deflater)){
            byte[] row=new byte[1+w*(alpha?4:3)];
            for(int y=0;y<h;y++){
                int i=1;
                for(int x=0;x<w;x++){
                    int pixel=solid!=0?solid:y<h/2?(x<w/2?RED:0x0000ff80):(x<w/2?0xff00ff00:GREEN);
                    row[i++]=(byte)(pixel>>>24);row[i++]=(byte)(pixel>>>16);row[i++]=(byte)(pixel>>>8);
                    if(alpha)row[i++]=(byte)pixel;
                }
                z.write(row);
            }
        }finally{deflater.end();}
        byte[] z=packed.toByteArray();
        for(int i=0;i<pieces;i++)chunk(out,"IDAT",Arrays.copyOfRange(z,i*z.length/pieces,(i+1)*z.length/pieces));
        chunk(out,"IEND",EMPTY);
        return result.toByteArray();
    }
    static String b64(byte[] bytes){return Base64.getEncoder().encodeToString(bytes);}
    static String rgb(int w,int h){try{return b64(png(w,h,false,RED,1,false,false));}
        catch(IOException impossible){throw new AssertionError(impossible);}}
    static String img(String value){return "<img src='"+PREFIX+value+"'>";}
    static byte[] document(String markup){
        String html="<!doctype html><style>body{margin:0;background:white}img{display:block}"+
                "div{height:320px}</style><body>"+markup+"<div></div></body>";
        return html.getBytes(StandardCharsets.US_ASCII);
    }
    static final class Step {
        final int op,gen,y,rc;
        final byte[] data;
        final String label;
        Step(int op,int gen,int y,int rc,byte[] data,String label){
            this.op=op;this.gen=gen;this.y=y;this.rc=rc;this.data=data;this.label=label;
        }
    }
    final ArrayList<Step> steps=new ArrayList<>();
    final int q,px,py,size;
    int gen=10,sent,done,paints,accepted,rejected;
    ByteBuffer out;
    byte[] first;
    int fallbackHeight;
    void open(String html){
        steps.add(new Step(1,++gen,0,0,document(html),"open"));
    }
    void paint(String label,int scroll){steps.add(new Step(2,gen,scroll,size,EMPTY,label));}
    void fixture(String label,String value){open(img(value));paint(label,0);}
    void reset(){
        int old=gen;
        steps.add(new Step(4,++gen,0,0,EMPTY,"reset"));
        steps.add(new Step(2,old,0,-2,EMPTY,"stale"));
    }
    PngQA(int scale)throws IOException{
        q=scale;px=W*q/4;py=H*q/4;size=px*py*4;
        String pattern=b64(png(64,64,true,0,1,false,false));
        String green=b64(png(64,64,false,GREEN,1,false,false));
        String red=rgb(64,64);
        fixture("quadrants",pattern);
        paint("offset",32);
        paint("return",0);
        reset();
        fixture("green",green);
        reset();
        fixture("reject invalid base64","!"+red);
        open(img(red)+img(green));paint("only first",0);
        open(img("!") + img(green));paint("reject invalid first",0);
        fixture("red width edge",rgb(512,32));
        fixture("red height edge",rgb(32,512));
        fixture("reject width",rgb(513,24));
        fixture("reject height",rgb(24,513));
        fixture("reject pixels",rgb(129,128));
        // 52 scanlines of 235 bytes, zlib 11 bytes, PNG framing 57 bytes = 12288.
        String edge=b64(png(78,52,false,RED,1,false,true));
        check(edge.length()==16384,"boundary fixture length");
        fixture("red encoded edge",edge);
        fixture("reject encoded length",b64(png(79,52,false,RED,1,false,true)));
        fixture("red chunk edge",b64(png(32,32,false,RED,62,false,true)));
        fixture("reject chunks",b64(png(32,32,false,RED,63,false,true)));
        String padded=b64(png(32,32,false,RED,1,false,true));
        check(padded.endsWith("=="),"padding fixture");
        fixture("reject missing padding",padded.substring(0,padded.length()-2));
        fixture("reject whitespace",padded.substring(0,16)+" "+padded.substring(16));
        fixture("reject ancillary",b64(png(32,32,false,RED,1,true,false)));
        byte[] blob=Base64.getDecoder().decode(red);
        fixture("reject truncation",b64(Arrays.copyOf(blob,blob.length-12)));
        fixture("reject trailing",b64(Arrays.copyOf(blob,blob.length+1)));
        blob[blob.length-13]^=1;
        fixture("reject IDAT CRC",b64(blob));
        blob[blob.length-13]^=1;
        blob[29]^=1;
        fixture("reject header CRC",b64(blob));
        reset();
        fixture("red recovery",red);
        steps.add(new Step(3,gen,0,0,EMPTY,"close"));
        steps.add(new Step(5,gen,0,0,EMPTY,"stop"));
    }
    void check(boolean pass,String message){
        if(!pass)throw new AssertionError("q="+q+" step="+sent+" "+message);
    }
    @Override byte[] next(long[] fields){
        check(sent==done&&sent<steps.size(),"unexpected next");
        Step s=steps.get(sent++);
        fields[0]=1;fields[1]=s.op;fields[2]=s.gen;fields[3]=sent;fields[7]=s.y;fields[8]=s.data.length;
        if(s.op==1){fields[4]=W;fields[5]=H;fields[6]=q;}
        return s.data;
    }
    @Override ByteBuffer reserve(int bytes){
        check(bytes==size&&steps.get(sent-1).rc==bytes&&out==null,"unexpected allocation");
        return out=ByteBuffer.allocateDirect(bytes);
    }
    int pixel(int x,int y){return out.getInt(((y*q/4)*px+x*q/4)*4);}
    void color(int x,int y,int expected){
        int actual=pixel(x,y);
        check(actual==expected,"at "+x+","+y+" expected RGBA "+Integer.toHexString(expected)+" got "+Integer.toHexString(actual));
    }
    @Override void complete(long generation,long sequence,int rc,int[] meta){
        Step s=steps.get(sent-1);
        check(generation==s.gen&&sequence==sent&&++done==sent&&rc==s.rc,s.label+" unexpected status "+rc);
        if(rc<=0){check(out==null&&meta==null,"control payload");return;}
        check(meta.length==4&&meta[1]==s.y&&meta[2]==px&&meta[3]==py,"paint metadata");
        paints++;
        if(s.label.startsWith("reject")){
            int sample=pixel(16,16);
            check(sample!=RED&&sample!=GREEN,s.label+" retained image ink");
            if(s.label.equals("reject invalid base64"))fallbackHeight=meta[0];
            if(s.label.equals("reject invalid first"))
                check(pixel(16,48)!=GREEN,"invalid first allowed second");
            else check(meta[0]==fallbackHeight,s.label+" changed fallback geometry");
            rejected++;
        }else{
            if(s.label.equals("quadrants")){
                check(meta[0]==384,"intrinsic image height "+meta[0]);
                color(16,16,RED);color(16,48,WHITE);color(48,48,GREEN);color(80,16,WHITE);
                int blended=pixel(48,16);
                check(blended==0x7f7fffff||blended==0x8080ffff,"half-alpha blue on white "+Integer.toHexString(blended));
                first=new byte[size];out.get(first);
            }else if(s.label.equals("offset")){
                color(48,16,GREEN);color(16,16,WHITE);
            }else if(s.label.equals("return")){
                byte[] now=new byte[size];out.get(now);
                check(Arrays.equals(first,now),"scroll return parity");
            }else if(s.label.equals("only first")){
                color(16,16,RED);
                check(pixel(16,80)!=GREEN,"second image decoded");
            }else color(16,16,s.label.equals("green")?GREEN:RED);
            accepted++;
        }
        out=null;
    }
    public static void main(String[] args)throws Exception{
        for(int q:new int[]{4,10,12}){
            PngQA a=new PngQA(q);
            int rc=a.runSession();
            a.check(rc==0&&a.done==a.steps.size(),"session incomplete rc="+rc);
            System.out.println("PASS host retained JNI PNG DPR="+q/4.0+" paints="+a.paints+
                " acceptedFrames="+a.accepted+" rejectedFrames="+a.rejected+" replies="+a.done);
        }
    }
}
