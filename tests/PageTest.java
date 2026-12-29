package io.meek.bloodreader;
import java.nio.file.*;
class PageTest {
 public static void main(String[] args)throws Exception {
   int count=0;
   for(int i=0;i<3;i++){if(Pages.index(Pages.URLS[i])!=i||Pages.index(" "+Pages.URLS[i].toUpperCase(java.util.Locale.ROOT)+" ")!=i)throw new Error();if(Pages.bytes(i).length>65536)throw new Error();Files.write(Paths.get("out/page-"+i+".html"),Pages.bytes(i));count+=3;}
   String home=Pages.html(0);
   for(String expected:new String[]{"<title>Home</title>","Go","Links","search: example.org","Open private tabs","JavaScript"}){
     if(!home.contains(expected))throw new Error("Missing home guidance: "+expected);count++;
   }
   for(String blocked:new String[]{"<script","<img","<button","<input","<a ","url(","@import","LIVE ALPHA"}){
     if(home.contains(blocked))throw new Error("Unexpected home element: "+blocked);count++;
   }
   for(String bad:new String[]{"https://example.com","blood://article/x","blood://gallery?x","javascript:alert(1)","file:///a","","blood://home#x",null}){if(Pages.index(bad)!=-1)throw new Error("bad route");count++;}
   for(int[] size:new int[][]{{390,720},{1080,1920},{800,400},{1,1},{999999,2},{Integer.MAX_VALUE,Integer.MAX_VALUE}}){int[] v=Pages.viewport(size[0],size[1]);if(v[0]<1||v[1]<1||v[0]>1080||v[1]>1920||(long)v[0]*v[1]>1048576)throw new Error("bad viewport");count++;}
   System.out.println(count+" route/viewport generation checks PASS");
 }
}
