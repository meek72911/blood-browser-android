package io.meek.bloodreader;

import java.net.URI;
import java.util.Locale;

/** Bounded response-only CSP diagnostics. No script, network, reporting or storage authority.
 * The trusted owner supplies the complete header list, preserving repeated fields and a
 * fresh opaque token per document. Never synthesize ABSENT from the old hasCsp bit. */
final class CspProvenance {
    enum Source { COMPLETE_HTML_200_NO_META, INCOMPLETE, REDIRECTED, META_OR_AMBIGUOUS, RESTORED }
    enum Status { ABSENT, BLOCK_ALL, REPORT_ONLY, RESTRICTED, REFUSED }
    enum Resource { EXTERNAL_SCRIPT_ELEMENT, IMAGE }
    enum Rule { UNSPECIFIED, SELF, NONE, UNKNOWN }

    private static final int MAX_FIELDS=128, MAX_HEADER=32768, MAX_POLICIES=4, MAX_POLICY=512;
    private static final String CSP="content-security-policy", REPORT=CSP+"-report-only";
    private static final CspProvenance REFUSED=new CspProvenance(null,null,Status.REFUSED,
        new Rules(Rule.UNKNOWN,Rule.UNKNOWN),new Rules(Rule.UNKNOWN,Rule.UNKNOWN),false);
    final Status status;
    final boolean reportOnlyPresent;
    private final Object documentId;
    private final URI document;
    private final Rules enforced,report;
    private CspProvenance(Object id,URI url,Status state,Rules enforce,Rules monitor,boolean reports){
        documentId=id;document=url;status=state;enforced=enforce;report=monitor;reportOnlyPresent=reports;
    }

    static CspProvenance capture(Source source,Object id,URI document,String[] names,String[] values){
        if(source!=Source.COMPLETE_HTML_200_NO_META||id==null||!supportedUrl(document)||
           names==null||values==null||names.length!=values.length||names.length>MAX_FIELDS)return REFUSED;
        Rules enforce=Rules.EMPTY,monitor=Rules.EMPTY;
        int bytes=0,policies=0;
        boolean present=false,reports=false;
        for(int i=0;i<names.length;i++){
            String name=names[i],value=values[i];
            if(name==null||value==null||name.length()>128||value.length()>4096||
               !name.matches("[!#$%&'*+.^_`|~0-9a-zA-Z-]+"))return REFUSED;
            bytes+=name.length()+value.length()+4;
            if(bytes>MAX_HEADER)return REFUSED;
            for(int j=0;j<value.length();j++){
                char c=value.charAt(j);
                if(c!='\t'&&(c<32||c>126))return REFUSED;
            }
            name=name.toLowerCase(Locale.ROOT);
            if(!name.equals(CSP)&&!name.equals(REPORT)){
                String normalized=name.replace('_','-');
                if(normalized.startsWith(CSP)||normalized.startsWith("x-content-security-policy")||
                   normalized.startsWith("x-webkit-csp"))return REFUSED;
                continue;
            }
            if(++policies>MAX_POLICIES||value.isEmpty()||value.length()>MAX_POLICY)return REFUSED;
            Rules parsed=Rules.parse(value);
            if(parsed==null)return REFUSED;
            if(name.equals(REPORT)){monitor=monitor.intersect(parsed);reports=true;}
            else{enforce=enforce.intersect(parsed);present=true;}
        }
        Status state=!present?(reports?Status.REPORT_ONLY:Status.ABSENT):
            (enforce.script==Rule.NONE&&enforce.image==Rule.NONE?Status.BLOCK_ALL:Status.RESTRICTED);
        return new CspProvenance(id,document,state,enforce,monitor,reports);
    }

    /** Diagnostic source-list results only. UNSPECIFIED is not an authorization. */
    Rule rule(Resource resource){return enforced.get(resource);}
    Rule reportRule(Resource resource){return report.get(resource);}
    boolean matchesSelf(Object id,URI current,Resource resource,URI target){
        return status!=Status.REFUSED&&documentId==id&&current!=null&&
            document.toString().equals(current.toString())&&rule(resource)==Rule.SELF&&
            supportedUrl(target)&&document.getRawAuthority().equals(target.getRawAuthority());
    }
    /** Additional review gate only. No automatic loads, even with an explicit self match. */
    boolean imageReviewCandidate(Object id,URI current,URI target){
        return !reportOnlyPresent&&matchesSelf(id,current,Resource.IMAGE,target);
    }
    boolean scriptExecutionAllowed(){return false;}

    private static boolean supportedUrl(URI url){
        if(url==null||url.toString().length()>2048||!"https".equals(url.getScheme())||
           url.getRawUserInfo()!=null||url.getRawQuery()!=null||url.getRawFragment()!=null||
           url.getPort()!=-1||url.getHost()==null||!url.getHost().equals(url.getRawAuthority()))return false;
        String host=url.getHost(),path=url.getRawPath();
        if(host.length()>253||path==null||path.contains("//")||!path.matches("[a-zA-Z0-9._~/-]*"))return false;
        for(String segment:path.split("/",-1))if(segment.equals(".")||segment.equals(".."))return false;
        String[] labels=host.split("\\.",-1);
        if(labels.length<2)return false;
        for(String label:labels)if(label.length()>63||!label.matches("[a-z0-9-]+")||
            label.startsWith("-")||label.endsWith("-"))return false;
        String suffix=labels[labels.length-1];
        return suffix.matches("[a-z]{2,63}")&&!suffix.matches("local|localhost|internal|lan|onion|test|invalid|home|arpa");
    }
    private static final class Rules {
        static final Rules EMPTY=new Rules(Rule.UNSPECIFIED,Rule.UNSPECIFIED);
        final Rule script,image;
        Rules(Rule script,Rule image){this.script=script;this.image=image;}
        Rule get(Resource resource){
            if(resource==Resource.EXTERNAL_SCRIPT_ELEMENT)return script;
            if(resource==Resource.IMAGE)return image;
            return Rule.UNKNOWN;
        }
        private static Rule strictest(Rule a,Rule b){
            if(a==Rule.NONE||b==Rule.NONE)return Rule.NONE;
            return a==Rule.SELF||b==Rule.SELF?Rule.SELF:Rule.UNSPECIFIED;
        }
        Rules intersect(Rules other){
            return new Rules(strictest(script,other.script),strictest(image,other.image));
        }
        static Rules parse(String raw){
            Rule fallback=Rule.UNSPECIFIED,script=null,element=null,image=null;
            String value=raw.trim().toLowerCase(Locale.ROOT);
            if(value.endsWith(";"))value=value.substring(0,value.length()-1);
            String[] directives=value.split(";",-1);
            if(directives.length>4)return null;
            for(String directive:directives){
                String[] pair=directive.trim().split("[ \t]+",-1);
                if(pair.length!=2)return null;
                Rule rule;
                if(pair[1].equals("'none'"))rule=Rule.NONE;
                else if(pair[1].equals("'self'"))rule=Rule.SELF;
                else return null;
                switch(pair[0]){
                    case "default-src":if(fallback!=Rule.UNSPECIFIED)return null;fallback=rule;break;
                    case "script-src":if(script!=null)return null;script=rule;break;
                    case "script-src-elem":if(element!=null)return null;element=rule;break;
                    case "img-src":if(image!=null)return null;image=rule;break;
                    default:return null;
                }
            }
            return new Rules(element!=null?element:script!=null?script:fallback,image!=null?image:fallback);
        }
    }
}
