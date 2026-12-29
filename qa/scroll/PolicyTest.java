package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
/** Deterministic, one input event per drained worker queue. */
public final class PolicyTest {
    private static final ArrayList<Integer> cache=new ArrayList<>(),requests=new ArrayList<>();
    private static final TileCoverage coverage=new TileCoverage();
    private static void drain(int y,int direction,boolean moving){
        for(int pass=0;pass<6;pass++){
            int[] a=new int[3];
            for(int i=0;i<cache.size();i++)a[i]=cache.get(i);
            coverage.rebuild(cache.size(),a[0],a[1],a[2],601,5000,2);
            int next=ArticleTiles.request(coverage,y,direction,moving);
            if(next==TileCoverage.NONE){
                assert coverage.nearest(y)==y;
                return;
            }
            requests.add(next);
            if(!moving&&next==y)cache.clear();
            cache.remove((Integer)next);
            if(cache.size()>=3){
                int victim=0;
                for(int i=1;i<cache.size();i++)if(Math.abs(cache.get(i)-y)>Math.abs(cache.get(victim)-y))victim=i;
                cache.remove(victim);
            }
            cache.add(next);
        }
        throw new AssertionError("prefetch loop at "+y);
    }
    public static void main(String[] args)throws Exception{
        if(!PolicyTest.class.desiredAssertionStatus())throw new AssertionError("use -ea");
        byte[] doc=Files.readAllBytes(Paths.get("article.html"));
        assert ArticleTiles.simple(doc);
        String[] denied={"<a href='/'>","<style>h1{position:fixed}</style>","<div style='left:0'>","<button>","<input>","<form>","<picture>","<img>","<iframe>","<meta http-equiv='refresh'>","<script>","<p id='a'>","<p class='a'>","<div","<svg>","<!--x-->","\0"};
        for(String unsafe:denied)assert !ArticleTiles.simple(("<p>a</p>"+unsafe).getBytes(StandardCharsets.UTF_8));
        assert !ArticleTiles.simple(null)&&!ArticleTiles.simple(new byte[0]);
        assert !ArticleTiles.simple(Arrays.copyOf(doc,65537));
        Object owner=new Object(),entry=new Object();
        ArticleTiles current=new ArticleTiles(43,owner,entry,doc);
        assert current.current(43,owner,entry,doc);
        assert !current.current(44,owner,entry,doc)&&!current.current(43,null,entry,doc);
        assert !current.current(43,new Object(),entry,doc)&&!current.current(43,owner,new Object(),doc);
        assert !current.current(43,owner,entry,doc.clone());
        for(int q=4;q<=16;q++){
            // Fractional ratios exercise the guard independently of pixel and fit restrictions.
            ViewportPlan plan=ViewportPlan.choose(60*q,100*q,q/4f);
            assert plan.scaleQ==q&&plan.fitsDisplay(60*q,100*q)&&plan.frameCap()==3;
            assert plan.canPhaseCache()==(q%4==0);
        }
        System.err.println("DPR guard pass. All 9 fractional quarter steps rejected with exact fit and three available slots.");
        int last=0,n=0;
        try(Scanner in=new Scanner(Paths.get("direct.trace"))){
            while(in.hasNextInt()){
                int y=in.nextInt();
                drain(y,Integer.compare(y,last),n>0);last=y;n++;
            }
        }
        drain(last,0,false);
        assert requests.get(requests.size()-1)==last&&n==97&&requests.size()<n/2;
        System.err.println("Policy pass. "+denied.length+" rejected snippets plus null, empty, size and five stale identity controls. Drained "+n+" requests to "+requests+".");
        for(int y:requests)System.out.print(y+" ");
        System.out.println();
    }
}
