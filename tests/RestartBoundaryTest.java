package io.meek.bloodreader;
import java.io.IOException;
import java.util.Arrays;
import static io.meek.bloodreader.CacheOwnerTest.*;

/** Codec only. An accepted URL is inert until the Activity receives an explicit command. */
public final class RestartBoundaryTest {
    public static void main(String[] args)throws Exception{
        String saved=ROOT+"unavailable";
        for(boolean grouped:new boolean[]{false,true}){
            BrowserState state=new BrowserState();
            if(grouped)ok(state.groupCurrent("Synthetic",true));
            ok(state.navigateNetwork(saved,ConditionalCacheTest.data(BODY)));
            ok(state.navigateNetwork(ROOT+"transient",new byte[]{2},true));
            byte[] snapshot=state.snapshot();
            for(int i=0;i<3;i++){
                state=BrowserState.restore(snapshot);
                BrowserState.Entry e=state.active().current();
                ok(saved.equals(e.url)&&e.html==null&&!e.imageEligible&&!e.noStore);
                ok(!e.fromCache&&e.cacheSession==null&&e.cacheRecord==null);
                ok(Arrays.equals(state.snapshot(),snapshot));
                // Model a failed manual reload. No result is committed.
                ok(!state.navigateNetwork(saved,null)&&e.html==null);
            }
            byte[] invalid=snapshot.clone();
            int start=new String(snapshot,"ISO-8859-1").indexOf(saved);
            ok(start>=0);invalid[start]='x';
            try{BrowserState.restore(invalid);throw new AssertionError("invalid URL");}
            catch(IOException expected){ok(true);}
        }
        System.out.println("PASS "+checks+" synthetic restart codec checks");
    }
}
