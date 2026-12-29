package io.meek.bloodreader;

/** Invert the exact destination rectangle, accounting for fractional raster padding. */
final class HitCoordinates {
    static int css(float position,int view,int drawn,int raster,int q,int limit){
        if(!Float.isFinite(position)||position<0||position>=view||position>=drawn||
           q<4||q>16||limit<1||limit>1920||raster!=ViewportPlan.raster(limit,q))return -1;
        int coordinate=(int)(position*(double)raster*4/(drawn*(double)q));
        return coordinate>=0&&coordinate<limit?coordinate:-1;
    }
}
