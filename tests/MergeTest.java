package io.meek.bloodreader;
import java.io.*;
import java.util.Arrays;
final class MergeTest {
 public static void main(String[] args)throws Exception{
  BrowserState b=new BrowserState();String x="https://example.org/path";
  if(b.mergeMarks(new String[]{x,x,RouteGate.EXAMPLE})!=2)throw new Error();
  if(!b.marked(x)||!b.isBookmarked(BrowserState.LIVE)||b.interchangeMarks().length!=2)throw new Error();
  byte[] old=b.snapshot();
  try{b.mergeMarks(new String[]{x+"/more","http://example.org"});throw new Error();}catch(IOException ok){}
  if(!Arrays.equals(old,b.snapshot()))throw new Error();
  String[] many=new String[64];for(int i=0;i<many.length;i++)many[i]=x+i;
  try{b.mergeMarks(many);throw new Error();}catch(IOException ok){}
  if(!Arrays.equals(old,b.snapshot()))throw new Error();
  BrowserState max=new BrowserState();max.mergeMarks(many);
  try{max.mergeMarks(new String[]{RouteGate.EXAMPLE});throw new Error();}catch(IOException ok){}
  try{max.toggleCurrentBookmark(BrowserState.LIVE,RouteGate.EXAMPLE);throw new Error();}catch(IOException ok){}
  if(max.interchangeMarks().length!=64)throw new Error();
  max.toggleWeb(many[0]);max.mergeMarks(new String[]{RouteGate.EXAMPLE});
  try{max.toggleWeb(x);throw new Error();}catch(IOException ok){}
  if(max.interchangeMarks().length!=64)throw new Error();
  System.out.println("Atomic bookmark merge, duplicate, legacy and overflow checks PASS");
 }
}
