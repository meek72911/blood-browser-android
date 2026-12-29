package io.meek.bloodreader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Active-document positions only. No URLs, response bytes or history serialization. */
final class InPage {
    private final int[] offsets=new int[32];
    private int index,last;
    void clear(){Arrays.fill(offsets,0);index=last=0;}
    boolean can(int direction){return direction==-1?index>0:direction==1&&index<last;}
    int move(int direction,int current){
        if(!can(direction))return -1;
        offsets[index]=current;
        index+=direction;
        return offsets[index];
    }
    void jump(int current,int target){
        if(current==target)return;
        offsets[index]=current;
        if(index==offsets.length-1){
            System.arraycopy(offsets,1,offsets,0,index);
            index--;
        }
        offsets[++index]=target;
        last=index;
    }

    // URI fragments are not form values. Decode percent escapes once and keep '+' literal.
    static byte[] target(byte[] raw)throws IOException{
        if(raw==null||raw.length==0||raw.length>2048||raw[0]!='#')throw new IOException();
        byte[] result=new byte[Math.min(512,raw.length-1)];
        int n=0;
        for(int i=1;i<raw.length;i++){
            int c=raw[i]&255;
            if(c=='%'){
                if(i+2>=raw.length)throw new IOException();
                int a=Character.digit((char)raw[++i],16),b=Character.digit((char)raw[++i],16);
                if(a<0||b<0)throw new IOException();
                c=a*16+b;
            }
            if(n>=result.length)throw new IOException();
            result[n++]=(byte)c;
        }
        String decoded=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(result,0,n)).toString();
        for(int i=0;i<decoded.length();i++)if(Character.isISOControl(decoded.charAt(i)))throw new IOException();
        if(decoded.contains(":~:"))throw new IOException();
        return Arrays.copyOf(result,n);
    }
}
