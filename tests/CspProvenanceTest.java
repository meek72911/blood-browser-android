package io.meek.bloodreader;

import java.net.URI;
import java.util.Arrays;
import static io.meek.bloodreader.CspProvenance.*;
import static io.meek.bloodreader.CspProvenance.Resource.*;
import static io.meek.bloodreader.CspProvenance.Rule.*;
import static io.meek.bloodreader.CspProvenance.Status.*;

public final class CspProvenanceTest {
    static final String ENFORCE="Content-Security-Policy",REPORT=ENFORCE+"-Report-Only";
    static final String DENY="default-src 'none'",ALLOW="default-src 'self'";
    static final Source VERIFIED=Source.COMPLETE_HTML_200_NO_META;
    static final URI PAGE=URI.create("https://example.org/a"), ASSET=URI.create("https://example.org/assets/x");
    static final Object ID=new Object();
    static int checks;
    static void ok(boolean value){if(!value)throw new AssertionError("CSP check "+checks);checks++;}
    static CspProvenance headers(String... pairs){
        String[] names=new String[pairs.length/2],values=new String[names.length];
        for(int i=0;i<names.length;i++){names[i]=pairs[i*2];values[i]=pairs[i*2+1];}
        CspProvenance p=capture(VERIFIED,ID,PAGE,names,values);
        ok(!p.scriptExecutionAllowed());
        return p;
    }
    static void refused(CspProvenance p){
        ok(p.status==REFUSED&&!p.scriptExecutionAllowed());
        ok(p.rule(EXTERNAL_SCRIPT_ELEMENT)==UNKNOWN&&p.rule(IMAGE)==UNKNOWN);
        ok(!p.matchesSelf(ID,PAGE,EXTERNAL_SCRIPT_ELEMENT,ASSET)&&!p.imageReviewCandidate(ID,PAGE,ASSET));
    }
    static void fallback(){
        Rule[] values={UNSPECIFIED,NONE,SELF};
        for(Rule d:values)for(Rule s:values)for(Rule e:values)for(Rule i:values){
            String raw=field("default-src",d)+field("script-src",s)+field("script-src-elem",e)+field("img-src",i);
            CspProvenance p=raw.isEmpty()?headers("Content-Type","text/html"):headers(ENFORCE,raw);
            Rule image=i==UNSPECIFIED?d:i;
            Rule script=e!=UNSPECIFIED?e:s!=UNSPECIFIED?s:d;
            ok(p.rule(IMAGE)==image&&p.rule(EXTERNAL_SCRIPT_ELEMENT)==script);
            ok(p.status==(raw.isEmpty()?ABSENT:script==NONE&&image==NONE?BLOCK_ALL:RESTRICTED));
            ok(p.matchesSelf(ID,PAGE,EXTERNAL_SCRIPT_ELEMENT,ASSET)==(script==SELF));
            ok(p.imageReviewCandidate(ID,PAGE,ASSET)==(image==SELF));
        }
    }
    static String field(String name,Rule value){
        return value==UNSPECIFIED?"":name+(value==SELF?" 'self';":" 'none';");
    }
    static void scope(){
        CspProvenance p=headers("content-SECURITY-policy","\tDEFAULT-SRC\t'SELF'; ");
        ok(!p.reportOnlyPresent&&p.imageReviewCandidate(ID,PAGE,ASSET));
        ok(!p.imageReviewCandidate(new Object(),PAGE,ASSET));
        ok(!p.imageReviewCandidate(ID,ASSET,ASSET));
        ok(!p.matchesSelf(ID,PAGE,null,ASSET));
        ok(!p.imageReviewCandidate(ID,null,ASSET)&&!p.imageReviewCandidate(ID,PAGE,null));
        for(String raw:new String[]{"https://other.org/","https://cdn.example.org/x","https://example.org.evil.org/x"})
            ok(!p.imageReviewCandidate(ID,PAGE,URI.create(raw)));
        for(String raw:new String[]{"http://example.org/x","https://example.org:443/x","https://x@example.org/x",
                "https://example.org/x?query","https://example.org/#f","https://example.org/a%2fx","https://example.org/a//x",
                "https://example.org/a/../x","https://localhost/x","https://127.0.0.1/x","https://x.local/x",
                "https://Example.org/x","https://example.org:/x","https://example.org/é","/x","data:text/plain,a",
                "https://example.org/"+repeat(2048)}){
            URI bad=URI.create(raw);
            ok(!p.imageReviewCandidate(ID,PAGE,bad));
            refused(capture(VERIFIED,ID,bad,new String[0],new String[0]));
        }
        for(Source source:Source.values())if(source!=VERIFIED)
            refused(capture(source,ID,PAGE,new String[0],new String[0]));
        refused(capture(null,ID,PAGE,new String[0],new String[0]));
        refused(capture(VERIFIED,null,PAGE,new String[0],new String[0]));
        refused(capture(VERIFIED,ID,null,new String[0],new String[0]));
    }
    static void multiple(){
        CspProvenance p=headers(REPORT,DENY);
        ok(p.status==REPORT_ONLY&&p.reportOnlyPresent);
        ok(p.rule(IMAGE)==UNSPECIFIED&&p.reportRule(IMAGE)==NONE);
        ok(!p.imageReviewCandidate(ID,PAGE,ASSET));
        p=headers(ENFORCE,ALLOW,REPORT,DENY);
        ok(p.status==RESTRICTED&&p.reportOnlyPresent);
        ok(p.rule(IMAGE)==SELF&&p.reportRule(IMAGE)==NONE);
        ok(p.matchesSelf(ID,PAGE,IMAGE,ASSET)&&!p.imageReviewCandidate(ID,PAGE,ASSET));
        p=headers(ENFORCE,"img-src 'none'",ENFORCE,"script-src 'none'",REPORT,"img-src 'self'");
        ok(p.status==BLOCK_ALL&&p.reportRule(IMAGE)==SELF);
        p=headers(ENFORCE,"script-src 'none';script-src-elem 'self'",ENFORCE,"default-src 'none'; img-src 'self'");
        ok(p.rule(EXTERNAL_SCRIPT_ELEMENT)==NONE&&p.rule(IMAGE)==SELF);
        p=headers(REPORT,"script-src 'self'",REPORT,"script-src 'none'");
        ok(p.status==REPORT_ONLY&&p.reportRule(EXTERNAL_SCRIPT_ELEMENT)==NONE);
        String[] names={ENFORCE},values={DENY};
        p=capture(VERIFIED,ID,PAGE,names,values);
        values[0]=ALLOW;names[0]=REPORT;
        ok(p.status==BLOCK_ALL&&!p.reportOnlyPresent);
    }
    static String repeat(int n){char[] x=new char[n];Arrays.fill(x,'x');return new String(x);}
    static void unsupported(){
        for(String raw:new String[]{""," ",";",";;",ALLOW+";;",ALLOW+";"+ALLOW,ALLOW+", "+DENY,
                "script-src","script-src *","script-src 'unsafe-inline'","script-src 'unsafe-eval'",
                "script-src 'strict-dynamic'","script-src 'nonce-synthetic'","script-src 'sha256-synthetic'",
                "img-src data:","img-src https:","img-src self","img-src https://example.org",
                "img-src 'self' 'none'","script-src-attr 'none'","object-src 'none'","sandbox","report-uri /x",
                "base-uri 'self'","upgrade-insecure-requests","connect-src 'none'","default-src 'ѕelf'",
                ALLOW+"\r\n"+REPORT,ALLOW+"\0",ALLOW+"\u007f",repeat(513),null}){
            refused(headers(ENFORCE,raw));
            refused(headers(ENFORCE,ALLOW,REPORT,raw));
        }
        for(String name:new String[]{null,"",ENFORCE+" ",ENFORCE+":" ,"Content_Security_Policy","X-WebKit-CSP",
                "X-Content-Security-Policy",ENFORCE+"-Unknown",repeat(129)})refused(headers(name,DENY));
        refused(headers(ENFORCE,ALLOW,REPORT,DENY,ENFORCE,ALLOW,REPORT,DENY,ENFORCE,ALLOW));
        refused(capture(VERIFIED,ID,PAGE,null,null));
        refused(capture(VERIFIED,ID,PAGE,new String[]{ENFORCE},new String[0]));
        refused(capture(VERIFIED,ID,PAGE,new String[129],new String[129]));
        String[] names=new String[8],values=new String[8];
        Arrays.fill(names,"X-Header");Arrays.fill(values,repeat(4096));
        refused(capture(VERIFIED,ID,PAGE,names,values));
        refused(headers("X-Header",repeat(4097)));
    }
    public static void main(String[] args){
        fallback();scope();multiple();unsupported();
        System.out.println("PASS "+checks+" synthetic CSP assertions, standalone evaluation only");
    }
}
