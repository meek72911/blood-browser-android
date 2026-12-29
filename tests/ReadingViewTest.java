package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

public class ReadingViewTest {
    static int checks;
    static void eq(Object expected,Object actual){
        if(!expected.equals(actual))throw new AssertionError("check "+checks+" expected ["+expected+"] got ["+actual+"]");
        checks++;
    }
    static String text(String html){return ReadingView.extract(html.getBytes(StandardCharsets.UTF_8));}
    static String repeat(char c,int count){char[] seq=new char[count];Arrays.fill(seq,c);return new String(seq);}
    static int oracle(String s,String q,int start,boolean backwards){
        if(q.length()>s.length())return -1;
        int first=-1,last=-1,chosen=-1;
        for(int j=0;j+q.length()<=s.length();j++){
            if(!s.regionMatches(true,j,q,0,q.length()))continue;
            if(first<0)first=j;
            last=j;
            if(backwards&&j<=start)chosen=j;
            if(!backwards&&j>=start&&chosen<0)chosen=j;
        }
        return chosen>=0?chosen:backwards?last:first;
    }
    public static void main(String[] args){
        eq("",ReadingView.extract(null));eq("",ReadingView.extract(new byte[]{(byte)0xff}));
        eq("",ReadingView.extract(new byte[65537]));eq(65536,text(repeat('a',65536)).length());
        eq("A\nB C\nD",text("<!DOCTYPE html><title>T</title><h1>A</h1><p> B  \t <em>C</em><br>D</p>"));
        eq("abc",text("a<Script type='text/plain'>a < b </scripted> XX </ScRiPt >b<style>a{}</style>c"));
        eq("A",text("A<style>never closed"));
        eq("B",text("<template><template>nested</template>still hidden</template>B"));
        eq("shown",text("<div hidden><div>secret</div>secret</div><div aria-hidden='true'>h</div><p title='a > b'>shown</p>"));
        eq("shown",text("<textarea>no</textarea><!-- comments --><iframe>no</iframe><input value='no'>shown"));
        eq("a < b &lt; &bad; & A 😀 � �",text("a < b &amp;lt; &bad; &amp;&#32;&#65; &#x1F600; &#xD800; &#0;"));
        eq("x y\na b",text("<table><tr><th>x</th><th>y</th></tr><tr><td>a</td><td>b</td></tr></table>"));
        eq("Rain\n  a   b\nc",text("<p>Rain</p><pre>  a   b\r\nc</pre>"));
        eq("Fish & chips",text(" Fish&nbsp; \n &amp;   chips  "));
        eq("A\nपुणे العربية 日本語 👩‍💻",text("\ufeffA<p lang='mr'>पुणे العربية 日本語 👩‍💻</p>"));
        eq("left right",text("left \u202Eright\u202C"));
        eq("ABC",text("A<b>B</b>C"));eq("x",text("x<!--unclosed"));
        eq(65536,text(repeat('&',65536)).length());
        eq(65536,text(repeat('<',65536)).length());
        eq(2,ReadingView.find("😀Été","été",0,false));
        eq(3,ReadingView.find("ab 🤔👋","🤔",2,false));
        eq(-1,ReadingView.find("😀","\ud83d",0,false));
        eq(0,ReadingView.find("𐐀","𐐨",0,false));
        eq(0,ReadingView.find("Σς","σΣ",0,false));
        eq(2,ReadingView.find("ab.*c",".*",0,false));
        eq(-1,ReadingView.find("x","",0,false));
        eq(-1,ReadingView.find(null,"hello",0,false));
        eq(-1,ReadingView.find("x",null,0,false));
        eq(-1,ReadingView.find(repeat('a',65536),repeat('a',257),0,false));
        eq(-1,ReadingView.find(repeat('a',65536),repeat('a',255)+"b",0,false));
        eq(65280,ReadingView.find(repeat('a',65536),repeat('a',256),-1,true));
        eq(1,ReadingView.find("aaa","AA",1,false));
        eq(0,ReadingView.find("aaa","AA",2,false));
        eq(1,ReadingView.find("aaa","AA",-1,true));
        Random rng=new Random(811);
        for(int k=0;k<2500;k++){
            StringBuilder sb=new StringBuilder();
            for(int j=1+rng.nextInt(80);j>0;j--)sb.append("aABb".charAt(rng.nextInt(4)));
            String s=sb.toString(),q=s.substring(0,1+rng.nextInt(Math.min(6,s.length())));
            int from=rng.nextInt(s.length()+4)-2;
            eq(oracle(s,q,from,true),ReadingView.find(s,q,from,true));
            eq(oracle(s,q,from,false),ReadingView.find(s,q,from,false));
        }
        System.out.println("PASS "+checks+" reader extraction, Unicode and literal find checks");
    }
}
