package io.meek.bloodreader;

/**
 * Computes exact physical rows for eligible 2.75x article scroll frames.
 * Requires two complete same-document PAINTs at the same scale, renderer,
 * epoch and revision. Caller must independently prove those properties.
 */
final class ExactRows {
    // On success, draw [skip,skip+cut) from the upper frame at [0,cut)
    // and [0,height-cut) from the lower frame at [cut,height). No stretch.
    int skip=-1,cut=-1;
    boolean plan(int q,int cssW,int cssH,int bitmapW,int bitmapH,int displayW,int displayH,
                 int pageHeight,int top,int y,int bottom){
        skip=cut=-1;
        if(q!=11||cssW<1||cssW>1080||cssH<8||cssH>1920||bitmapW!=(cssW*11+3)/4||
           bitmapH!=(cssH*11+3)/4||bitmapW!=displayW||bitmapH!=displayH||
           3L*bitmapW*bitmapH>6000000||pageHeight<cssH||pageHeight>16384||
           top<0||top>=y||y>=bottom||bottom>pageHeight-cssH||bottom-top>cssH-8)return false;
        if(((y-top)|(bottom-y))%4!=0)return false;
        int offset=((y-top)/4)*11, split=((bottom-y)/4)*11;
        if(offset<=0||split<=0||offset+split>bitmapH)return false;
        skip=offset;
        cut=split;
        return true;
    }
}
