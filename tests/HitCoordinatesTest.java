package io.meek.bloodreader;
public final class HitCoordinatesTest {
    public static void main(String[] args){
        int count=0;
        for(int q=4;q<=16;q++)for(int size:new int[]{1,17,321,390,601,1080,1920}){
            int pixels=ViewportPlan.raster(size,q);
            for(int view:new int[]{Math.max(1,pixels-2),pixels,pixels+1,720,1080}){
                int drawn=pixels>=view&&pixels-view<=2?pixels:view;
                for(int i=0;i<view;i++){
                    int css=HitCoordinates.css(i+.5f,view,drawn,pixels,q,size);
                    long numerator=(2L*i+1)*pixels*2;
                    int expect=(int)(numerator/(drawn*q));
                    if(css!=(expect<size?expect:-1))throw new AssertionError(q+" "+size+" "+i);
                    count++;
                }
                for(float outside:new float[]{-1f,view,Float.NaN,Float.POSITIVE_INFINITY})
                    if(HitCoordinates.css(outside,view,drawn,pixels,q,size)!=-1)throw new AssertionError();
            }
        }
        System.out.println("PASS "+count+" hit mappings plus invalid edges across 13 DPR levels");
    }
}
