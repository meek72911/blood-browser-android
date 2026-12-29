package io.meek.bloodreader;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;

/** Host JNI structural form discovery only. No URL is opened or submitted. */
public final class SearchQA extends RetainedWorker {
    static final String INPUT="<input type='search' name='q'>";
    static final String FORM="<form action='/find'>"+INPUT+"<button>Go</button></form>";
    static final int W=360,H=200;
    static final byte[] EMPTY=new byte[0];
    static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static final class Step {
        final int op,gen,status,invalidField;
        final byte[] input,output;
        final int[] meta;
        Step(int op,int gen,int status,byte[] input,int invalidField,byte[] output,int[] meta){
            this.op=op;this.gen=gen;this.status=status;this.input=input;this.invalidField=invalidField;
            this.output=output;this.meta=meta;
        }
    }
    final int q;
    int generation=10,sent,done,paints,matches,misses,invalid,stale;
    final ArrayList<Step> steps=new ArrayList<>();
    byte[] firstPaint;
    ByteBuffer out;
    void control(int op,int gen,int status,byte[] payload,int bad){
        steps.add(new Step(op,gen,status,payload,bad,EMPTY,null));
    }
    void open(String content){
        control(1,++generation,0,utf("<!doctype html><meta charset='utf-8'><body>"+content+"</body>"),0);
    }
    void paint(){steps.add(new Step(2,generation,(W*q/4)*(H*q/4)*4,EMPTY,0,EMPTY,null));}
    void expect(String action,String name){
        byte[] output=utf(action+name);
        steps.add(new Step(8,generation,output.length,EMPTY,0,output,new int[]{utf(action).length,utf(name).length,0,0}));
    }
    void miss(String html){open(html);control(8,generation,0,EMPTY,0);}
    SearchQA(int scale){
        q=scale;
        control(8,generation,-2,EMPTY,0);
        open(FORM);
        paint();
        expect("/find","q");
        for(int i=4;i<=7;i++)control(8,generation,-1,EMPTY,i);
        control(8,generation,-1,new byte[]{1},0);
        control(8,generation-1,-2,EMPTY,0);
        control(8,0,-2,EMPTY,0);
        expect("/find","q");
        paint(); // Discovery and rejection must leave the retained frame unchanged.
        open("<form role='search' method='GET'><input name='term' value='fixture-marker'></form>");
        control(8,generation-1,-2,EMPTY,0);
        expect("","term");
        open("<form action='/x&amp;y' role='search'><input type=text name='\u092a\u0941\u0923\u0947'></form>");
        expect("/x&y","\u092a\u0941\u0923\u0947");
        char[] path=new char[2047];
        Arrays.fill(path,'a');path[0]='/';
        String edge=new String(path);
        open(FORM.replace("/find",edge));
        expect(edge,"q");
        miss(FORM.replace("/find",edge+"b"));
        for(String html:new String[]{
                "",INPUT,FORM+FORM,FORM+"<input name=extra>",FORM.replace("<form ","<form method='POST' "),
                FORM.replace("<form ","<form target='_blank' "),FORM.replace("<form ","<form hidden "),
                FORM.replace(INPUT,INPUT+"<input type='hidden' name='token' value='fixture-marker'>"),
                FORM.replace(INPUT,"<input type=password name=q>"),FORM.replace(INPUT,"<input type=text name=q>"),
                FORM.replace(INPUT,"<input type=search>"),FORM.replace(INPUT,"<input type=search disabled name=q>"),
                FORM.replace(INPUT,"<input type=search name=q readonly>"),FORM.replace(INPUT,"<input type=search name=q form='x'>"),
                FORM.replace(INPUT,"<input type=search name=q style='display:none'>"),
                FORM.replace("<button>","<button name='submit'>"),FORM.replace("<button>","<button formaction='/override'>"),
                FORM.replace("<button>","<button type=reset>"),"<base href='/other/'>"+FORM,
                FORM.replace("/find","/find?inherited=value"),FORM.replace("/find","/find#fragment"),
                FORM.replace("/find","//example.org/find"),FORM.replace("/find","http://example.org/find")})
            miss(html);
        control(3,generation,0,EMPTY,0);
        control(8,generation,-2,EMPTY,0);
        open(FORM);
        expect("/find","q");
        control(4,generation+1,0,EMPTY,0);
        control(8,generation,-2,EMPTY,0);
        control(5,generation+1,0,EMPTY,0);
    }
    void check(boolean ok,String reason){
        if(!ok)throw new AssertionError("q="+q+" command="+sent+" "+reason);
    }
    @Override byte[] next(long[] fields){
        check(sent==done&&sent<steps.size(),"unexpected next");
        Step s=steps.get(sent++);
        fields[0]=1;fields[1]=s.op;fields[2]=s.gen;fields[3]=sent;fields[8]=s.input.length;
        if(s.op==1){fields[4]=W;fields[5]=H;fields[6]=q;}
        if(s.invalidField!=0)fields[s.invalidField]=1;
        return s.input;
    }
    @Override ByteBuffer reserve(int count){
        Step s=steps.get(sent-1);
        check(out==null&&count>0&&s.status==count,"unexpected allocation "+count);
        check(s.op==2||(s.op==8&&count<=2048),"unexpected payload type");
        return out=ByteBuffer.allocateDirect(count);
    }
    @Override void complete(long gen,long seq,int rc,int[] meta){
        Step s=steps.get(sent-1);
        check(gen==s.gen&&seq==sent&&++done==sent,"reply ownership");
        check(rc==s.status,"expected "+s.status+" got "+rc);
        if(rc<=0){
            check(meta==null&&out==null,"unexpected data on rejected command");
            if(s.op==8){if(rc==0)misses++;if(rc==-1)invalid++;if(rc==-2)stale++;}
            return;
        }
        byte[] bytes=new byte[rc];out.get(bytes);out=null;
        if(s.op==2){
            check(meta.length==4&&meta[1]==0&&meta[2]==W*q/4&&meta[3]==H*q/4,"paint metadata");
            if(firstPaint==null)firstPaint=bytes;
            else check(Arrays.equals(firstPaint,bytes),"discovery changed frame");
            paints++;
        }else{
            check(Arrays.equals(s.meta,meta),"incorrect UTF-8 metadata");
            check(Arrays.equals(s.output,bytes),"unexpected action, name or extra values");
            matches++;
        }
    }
    public static void main(String[] args){
        for(int scale:new int[]{4,10,12}){
            SearchQA a=new SearchQA(scale);
            int rc=a.runSession();
            a.check(rc==0&&a.done==a.steps.size(),"session incomplete rc="+rc);
            System.out.println("PASS host retained JNI search DPR="+scale/4.0+" paints="+a.paints+
                " matches="+a.matches+" miss="+a.misses+" invalid="+a.invalid+" stale="+a.stale+" replies="+a.done);
        }
    }
}
