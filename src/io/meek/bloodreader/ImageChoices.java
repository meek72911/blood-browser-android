package io.meek.bloodreader;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Decode a retained list for review. No networking or implicit approval.
 * The browser owner checks imagePage(), live generation, request and renderer identity
 * before listing, after confirmation and before delivering bytes. */
final class ImageChoices {
    final int slot;
    final long generation,ticket;
    final RouteGate.Approved target;

    private ImageChoices(int slot,long generation,long ticket,RouteGate.Approved target){
        this.slot=slot;
        this.generation=generation;
        this.ticket=ticket;
        this.target=target;
    }

    static List<ImageChoices> review(String page,byte[] document,boolean imagePage,int filter,
                                     long generation,long ticket,byte[] packed,int[] sizes){
        if(!imagePage || generation<=0 || ticket<=0 || sizes==null || sizes.length!=4 ||
                packed==null || packed.length<1 || packed.length>2048) return Collections.emptyList();
        int remaining=packed.length;
        boolean ended=false;
        for(int length:sizes){
            if(length==0){ended=true;continue;}
            if(ended || length<0 || length>remaining)return Collections.emptyList();
            remaining-=length;
        }
        if(remaining!=0)return Collections.emptyList();
        int offset=0;
        ArrayList<ImageChoices> choices=new ArrayList<>(4);
        for(int i=0;i<4&&sizes[i]!=0;i++){
            byte[] src=Arrays.copyOfRange(packed,offset,offset+sizes[i]);
            offset+=sizes[i];
            try{
                RouteGate.Approved target=ImageRequest.approve(page,src);
                if(!ImageRequest.declared(document,src) || TrackerBlocker.blocks(filter,target.url))continue;
                for(ImageChoices previous:choices)
                    if(previous.target.url.equals(target.url))return Collections.emptyList();
                choices.add(new ImageChoices(i+1,generation,ticket,target));
            }catch(IOException denied){
                // Refusing one slot must not silently change the indices of the rest.
            }
        }
        return Collections.unmodifiableList(choices);
    }
}
