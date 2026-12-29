package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import io.meek.bloodreader.RouteGate.Approved;

/** Staged only. Caller supplies the protected confirmation, trusted document generation,
 * tracker decision and a live storage reservation. No persistent or cacheable result. */
final class FirstPartyTransport {
    static final class Document {
        final String url;
        final byte[] html;
        final boolean noStore=true,imageAllowed=false,cacheAllowed=false;
        private Document(String url,byte[] html){this.url=url;this.html=html;}
    }
    interface Wire {void send(FirstPartyTransport request)throws IOException;}
    final Approved target;
    final SecureHttps.Cancellation cancellation;
    private final FirstPartySession session;
    private final FirstPartySession.Request request;
    private final Object initiator;
    private final BooleanSupplier current;
    private final byte[][] fields=new byte[SessionCookies.PER_ORIGIN][];
    private int count;
    private boolean written,read,connection;
    private byte[] html;
    private FirstPartyTransport(FirstPartySession session,FirstPartySession.Request request,
                                Object initiator,Approved target,BooleanSupplier current){
        this.session=session;this.request=request;this.initiator=initiator;this.target=target;
        this.current=current;cancellation=request.cancellation;
    }
    private static IOException refused(){return new IOException("Session request refused");}
    private boolean allowed(){
        try{return !Thread.currentThread().isInterrupted()&&current.getAsBoolean();}
        catch(RuntimeException unavailable){return false;}
    }
    private void check()throws IOException{
        cancellation.check();
        if(!allowed()||!session.current(request,initiator))throw refused();
        cancellation.check();
    }
    static Document load(StorageLifetime.Reservation lease,FirstPartySession.Request grant,
                         Object initiator,Object next,Approved target,BooleanSupplier current)throws IOException{
        return load(lease,grant,initiator,next,target,current,SecureHttps::firstParty);
    }
    static Document load(StorageLifetime.Reservation lease,FirstPartySession.Request grant,
                         Object initiator,Object next,Approved target,BooleanSupplier current,Wire wire)throws IOException{
        if(lease==null||grant==null||wire==null||current==null||next==null||next==initiator)throw refused();
        FirstPartySession s=lease.session();
        if(s==null||!s.claim(grant,initiator,target))throw refused();
        FirstPartyTransport job=new FirstPartyTransport(s,grant,initiator,target,current);
        boolean delivered=false,committed=false;
        try{
            job.check();
            if(!SecureHttps.validate(grant.target).toASCIIString().equals(target.url.toASCIIString()))throw refused();
            wire.send(job);
            job.check();
            if(job.html==null||!s.complete(grant,initiator,next,target,true,200,0,false,
                                          Arrays.copyOf(job.fields,job.count)))throw refused();
            committed=true;
            if(!job.allowed()||!s.published(next))throw refused();
            job.cancellation.check();
            Document result=new Document(grant.target,job.html);
            delivered=true;
            return result;
        }finally{
            for(byte[] field:job.fields)if(field!=null)Arrays.fill(field,(byte)0);
            if(!delivered){
                if(job.html!=null)Arrays.fill(job.html,(byte)0);
                if(committed)s.close();else s.abort(grant);
            }
        }
    }
    void write(OutputStream out)throws IOException{
        check();
        if(written)throw refused();
        byte[] header=session.issue(request,initiator,target);
        byte[] message=null;
        try{
            String path=target.url.getRawPath();
            byte[] prefix=("GET "+(path.isEmpty()?"/":path)+" HTTP/1.1\r\nHost: "+target.url.getHost()+
                "\r\nAccept: text/html, text/plain;q=0.9\r\nAccept-Encoding: identity\r\n"+
                "User-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n"+
                (header==null?"":"Cookie: ")).getBytes(StandardCharsets.US_ASCII);
            int n=header==null?0:header.length;
            message=Arrays.copyOf(prefix,prefix.length+n+(header==null?2:4));
            if(header!=null)System.arraycopy(header,0,message,prefix.length,n);
            for(int i=prefix.length+n;i<message.length;i+=2){message[i]=13;message[i+1]=10;}
            check();
            out.write(message);out.flush();written=true;
        }finally{
            if(header!=null)Arrays.fill(header,(byte)0);
            if(message!=null)Arrays.fill(message,(byte)0);
        }
    }
    void receive(InputStream input)throws IOException{
        check();
        if(!written||read)throw refused();
        read=true;
        html=SecureHttps.firstPartyBody(input,this);
        check();
    }
    // Keep Set-Cookie values out of header maps and immutable HTTP line Strings.
    String headerLine(SecureHttps.Framing f)throws IOException{
        byte[] buf=f.buf;
        int n=0;
        while(true){
            int c=f.in.read();
            if(c<0||++f.metadata>SecureHttps.MAX_HEADER)throw refused();
            if(c==13){
                if(f.in.read()!=10||++f.metadata>SecureHttps.MAX_HEADER)throw refused();
                break;
            }
            if(c<32||c>126||n>=SecureHttps.MAX_LINE)throw refused();
            buf[n++]=(byte)c;
        }
        if(n==0)return "";
        int sep=0;while(sep<n&&buf[sep]!=':')sep++;
        if(sep==0||sep>=n)throw refused();
        String name=new String(buf,0,sep,StandardCharsets.US_ASCII);
        if(!name.equalsIgnoreCase("set-cookie"))return new String(buf,0,n,StandardCharsets.US_ASCII);
        int start=sep+1;
        while(start<n&&buf[start]==' ')start++;
        if(count>=fields.length||start==n||n-start>SessionCookies.MAX_LINE)throw refused();
        byte[] value=fields[count++]=Arrays.copyOfRange(buf,start,n);
        Arrays.fill(buf,0,n,(byte)0);
        // Only strict session cookies and an explicit deletion are in scope.
        int semi=0;while(semi<value.length&&value[semi]!=';')semi++;
        if(semi==value.length)throw refused();
        String attrs=new String(value,semi+1,value.length-semi-1,StandardCharsets.US_ASCII);
        for(String raw:attrs.split(";",-1)){
            String a=raw.trim();
            if(a.regionMatches(true,0,"expires=",0,8)||
               (a.regionMatches(true,0,"max-age=",0,8)&&!a.equalsIgnoreCase("max-age=0")))throw refused();
        }
        return null;
    }
    void checkHeader(String name,String value)throws IOException{
        switch(name){
            case "date": case "content-type": case "content-length": return;
            case "connection":
                if(connection||!value.equalsIgnoreCase("close"))throw refused();
                connection=true;return;
            case "cache-control":
                if(value.equalsIgnoreCase("no-cache")||value.equalsIgnoreCase("max-age=0"))return;
                throw refused();
            default: throw refused();
        }
    }
}
