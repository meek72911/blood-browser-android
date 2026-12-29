package io.meek.bloodreader;

import java.io.*;
import java.net.*;
import java.security.KeyStore;
import javax.net.ssl.*;

/** Host only. Temporary fixture trust is local to these sockets, never installed globally. */
public final class TransportIntegrationTest {
    static void handshake(SSLContext server,SSLContext client,String host,boolean expected)throws Exception {
        InetAddress loopback=InetAddress.getLoopbackAddress();
        try(SSLServerSocket listener=(SSLServerSocket)server.getServerSocketFactory().createServerSocket(0,1,loopback)){
            listener.setSoTimeout(4000);
            Thread worker=new Thread(()->{
                try(SSLSocket socket=(SSLSocket)listener.accept()){
                    socket.setSoTimeout(4000);
                    socket.startHandshake();
                }catch(IOException e){ /* peer abort expected on negative fixtures */ }
            });
            worker.setDaemon(true);
            worker.start();
            boolean accepted;
            try(Socket raw=new Socket(loopback,listener.getLocalPort());
                SSLSocket tls=(SSLSocket)client.getSocketFactory().createSocket(raw,host,443,true)){
                tls.setSoTimeout(4000);
                try {
                    SecureHttps.startTls(tls,host);
                    accepted=true;
                }catch(SSLHandshakeException rejected){accepted=false;}
            }
            worker.join(5000);
            if(worker.isAlive()||accepted!=expected)throw new AssertionError("TLS acceptance "+host);
        }
    }
    static void localTls(String fixture)throws Exception{
        char[] password=System.getenv("BLOOD_TLS_FIXTURE_PASSWORD").toCharArray();
        KeyStore keys=KeyStore.getInstance("PKCS12");
        try(InputStream input=new FileInputStream(fixture)){keys.load(input,password);}
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys,password);
        SSLContext server=SSLContext.getInstance("TLS");
        server.init(km.getKeyManagers(),null,null);
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null,null);
        trust.setCertificateEntry("fixture",keys.getCertificate("fixture"));
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        SSLContext trusted=SSLContext.getInstance("TLS");trusted.init(null,tm.getTrustManagers(),null);
        SSLContext platform=SSLContext.getInstance("TLS");platform.init(null,null,null);
        handshake(server,trusted,"valid.example",true);
        handshake(server,trusted,"wrong.example",false);
        handshake(server,platform,"valid.example",false);
        System.out.println("PASS loopback TLS 3/3: matching fixture, wrong host rejected, untrusted issuer rejected");
    }
    static void replay(String file)throws Exception{
        try(InputStream in=new FileInputStream(file)){
            SecureHttps.Response r=SecureHttps.parse(in);
            byte[] html=NetworkDocument.html(r.contentType,r.text);
            if(!r.text.contains("Example Domain"))throw new AssertionError("unexpected fixture");
            System.out.println("PASS offline example.com replay: "+r.contentType+" bytes="+html.length+
                " links="+NetworkDocument.links(RouteGate.EXAMPLE,html).size());
        }
    }
    static void live()throws Exception{
        long start=System.nanoTime();
        RouteGate.Approved route=RouteGate.fromUserGo("example.com");
        try{
            SecureHttps.Page p=SecureHttps.fetch(route.url.toASCIIString(),new SecureHttps.Cancellation(),route);
            if(!p.text.contains("Example Domain"))throw new AssertionError("unexpected response");
            System.out.println("PASS direct example.com fetch, bytes="+NetworkDocument.html(p.contentType,p.text).length);
        }catch(IOException e){
            System.out.println("FAIL direct example.com fetch: "+e.getClass().getSimpleName()+" "+NetworkDocument.failure(e));
            throw e;
        }finally{System.out.println("Direct fetch elapsed ms="+(System.nanoTime()-start)/1000000);}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0){System.out.println("SKIP optional transport probes. See docs/NETWORK.md for fixture setup.");return;}
        if(args.length==2&&"tls".equals(args[0]))localTls(args[1]);
        else if(args.length==2&&"replay".equals(args[0]))replay(args[1]);
        else if(args.length==1&&"live".equals(args[0]))live();
        else throw new IllegalArgumentException("tls fixture.p12 | replay example.http | live");
    }
}
