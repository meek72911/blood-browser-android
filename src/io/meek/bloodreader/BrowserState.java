package io.meek.bloodreader;
import java.util.ArrayList;
import java.io.*;
/** Local v1 stores route IDs. Opt-in encrypted snapshots exclude transient entries, HTML and bitmaps. */
final class BrowserState {
 static final int MAX_TABS=6,MAX_HISTORY=32,MAX_SCROLL=16384,LOCAL_COUNT=3,LIVE=3,MAX_HTML=65536,MAX_NET_PAGES=3,MAX_ENCODING=4096;
 static final class Entry{
  final int route;int scroll;String url;byte[] html;boolean noStore,imageEligible,fromCache;SecureHttps.CacheSession cacheSession;Object cacheRecord;
  Entry(int route,int scroll){this.route=route;this.scroll=scroll;}
 }
 static final class Tab{
  final ArrayList<Entry> history=new ArrayList<>();
  int at=0;
  private String group="";
  String group(){return group;}
  Tab(){history.add(new Entry(0,0));}
  Entry current(){return history.get(at);}
  void discardTransient(){
   if(!current().noStore)return;
   Entry dead=history.remove(at);
   dead.url=null;dead.html=null;dead.scroll=0;
   if(history.isEmpty())history.add(new Entry(0,0));
   at=Math.max(0,at-1);
  }
  boolean canBack(){return at>0;}
  boolean canForward(){return at+1<history.size();}
 }
 private final ArrayList<Tab> tabs=new ArrayList<>();
 private final ArrayList<Integer> bookmarks=new ArrayList<>(),recent=new ArrayList<>();
 private int active=0;
 BrowserState(){tabs.add(new Tab());}
 int size(){return tabs.size();}
 int activeIndex(){return active;}
 Tab active(){return tabs.get(active);}
 Tab tab(int index){return tabs.get(index);}
 static boolean route(int r){return r>=0&&r<=LIVE;}
 static int clamp(int y){return Math.min(MAX_SCROLL,Math.max(0,y));}
 void scroll(int y){active().current().scroll=clamp(y);}
 void visit(int route){if(!route(route))return;recent.remove((Integer)route);recent.add(0,route);}
 boolean navigate(int route){
  if(route<0||route>=LOCAL_COUNT)return false;
  Tab t=active();t.discardTransient();
  if(t.current().route==route){t.current().scroll=0;visit(route);return true;}
  while(t.history.size()>t.at+1)t.history.remove(t.history.size()-1);
  t.history.add(new Entry(route,0));
  if(t.history.size()>MAX_HISTORY)t.history.remove(0);
  t.at=t.history.size()-1;visit(route);return true;
 }
 boolean jump(int n){
  Tab t=active();
  if(n<0||n>=t.history.size()||n==t.at)return false;
  if(t.current().noStore&&n>t.at)n--;
  t.discardTransient();t.at=n;visitEntry(t.current());return true;
 }
 boolean move(int d){return (d==1||d==-1)&&jump(active().at+d);}
 boolean newTab(){if(tabs.size()>=MAX_TABS)return false;active().discardTransient();tabs.add(new Tab());active=tabs.size()-1;visit(0);return true;}
 boolean select(int i){if(i<0||i>=tabs.size())return false;if(i!=active)active().discardTransient();active=i;return true;}
 void closeActive(){active().discardTransient();Tab closed=tabs.remove(active);for(Entry e:closed.history)e.html=null;if(tabs.isEmpty())tabs.add(new Tab());active=Math.min(active,tabs.size()-1);}
 private void visitEntry(Entry e){if(e.noStore)return;if(e.route<LOCAL_COUNT||RouteGate.knownExample(e.url))visit(e.route);}
 boolean navigateNetwork(String url,byte[] bytes){return navigateNetwork(url,bytes,false);}
 boolean navigateNetwork(String url,byte[] bytes,boolean noStore){
  if(url==null||bytes==null||bytes.length<1||bytes.length>MAX_HTML)return false;
  try{RouteGate.absolute(url);}catch(java.io.IOException e){return false;}
  Tab t=active();if(t.current().noStore&&!url.equals(t.current().url))t.discardTransient();Entry e=t.current();
  if(e.route!=LIVE||!url.equals(e.url)){while(t.history.size()>t.at+1)t.history.remove(t.history.size()-1);e=new Entry(LIVE,0);e.url=url;t.history.add(e);if(t.history.size()>MAX_HISTORY)t.history.remove(0);t.at=t.history.size()-1;}
  e.html=bytes;e.imageEligible=false;e.fromCache=false;e.cacheSession=null;e.cacheRecord=null;e.noStore=noStore;int count=0;for(Entry x:t.history)if(x.html!=null)count++;
  for(Entry x:t.history){if(count<=MAX_NET_PAGES)break;if(x!=e&&x.html!=null){x.html=null;count--;}}
  visitEntry(e);return true;
 }
 boolean isBookmarked(int r){return bookmarks.contains(r);}
 boolean toggleBookmark(int r){if(!route(r))return false;if(bookmarks.remove((Integer)r))return false;bookmarks.add(r);return true;}
 int[] bookmarks(){return toArray(bookmarks);}
 int[] recent(){return toArray(recent);}
 void clearBookmarks(){bookmarks.clear();}
 void clearTabs(){active().discardTransient();tabs.clear();tabs.add(new Tab());active=0;recent.clear();}
 void clearRecent(){recent.clear();}
 private static int[] toArray(ArrayList<Integer> a){int[] out=new int[a.size()];for(int i=0;i<a.size();i++)out[i]=a.get(i);return out;}
 private static void writeList(StringBuilder b,ArrayList<Integer> a){for(int i=0;i<a.size();i++){if(i>0)b.append(',');b.append(a.get(i));}}
 /** Process-death restore drops live route entries; only local tab history and route-ID bookmarks/recent remain. */
 String encode(){
  StringBuilder b=new StringBuilder("1|").append(active).append('|');
  for(int i=0;i<tabs.size();i++){
   if(i>0)b.append(';');Tab t=tabs.get(i);ArrayList<Entry> local=new ArrayList<>();int at=-1;
   for(int j=0;j<t.history.size();j++){Entry e=t.history.get(j);if(e.route<LOCAL_COUNT){local.add(e);if(j<=t.at)at=local.size()-1;}}
   if(local.isEmpty()){local.add(new Entry(0,0));at=0;}else if(at<0)at=0;
   b.append(at).append(':');
   for(int j=0;j<local.size();j++){if(j>0)b.append(',');Entry e=local.get(j);b.append(e.route).append('.').append(clamp(e.scroll));}
  }
  b.append('|');writeList(b,bookmarks);b.append('|');writeList(b,recent);return b.toString();
 }
 private static int number(String x,int max){if(x.length()<1||x.length()>5)throw new IllegalArgumentException();int n=0;for(int i=0;i<x.length();i++){char c=x.charAt(i);if(c<'0'||c>'9')throw new IllegalArgumentException();n=n*10+c-'0';}if(n>max)throw new IllegalArgumentException();return n;}
 private static void readList(String raw,ArrayList<Integer> out){
  if(raw.isEmpty())return;
  String[] parts=raw.split(",",-1);if(parts.length>LIVE+1)throw new IllegalArgumentException();
  for(String p:parts){int r=number(p,LIVE);if(out.contains(r))throw new IllegalArgumentException();out.add(r);}
 }
 static BrowserState decode(String data){
  try{
   if(data==null||data.length()>MAX_ENCODING)return new BrowserState();
   String[] all=data.split("\\|",-1);if(all.length!=5||!"1".equals(all[0]))throw new IllegalArgumentException();
   String[] rawTabs=all[2].split(";",-1);if(rawTabs.length<1||rawTabs.length>MAX_TABS)throw new IllegalArgumentException();
   int active=number(all[1],rawTabs.length-1);BrowserState s=new BrowserState();s.tabs.clear();
   for(String raw:rawTabs){String[] parts=raw.split(":",-1);if(parts.length!=2)throw new IllegalArgumentException();String[] es=parts[1].split(",",-1);if(es.length<1||es.length>MAX_HISTORY)throw new IllegalArgumentException();
    Tab t=new Tab();t.history.clear();t.at=number(parts[0],es.length-1);
    for(String v:es){String[] kv=v.split("\\.",-1);if(kv.length!=2)throw new IllegalArgumentException();t.history.add(new Entry(number(kv[0],LOCAL_COUNT-1),number(kv[1],MAX_SCROLL)));}
    s.tabs.add(t);
   }
   s.active=active;readList(all[3],s.bookmarks);readList(all[4],s.recent);return s;
  }catch(IllegalArgumentException e){return new BrowserState();}
 }

 // Separate opt-in format for ciphertext storage only. The v1 codec stays local-only.
 static final int MAX_BOOKMARKS=64, MAX_SNAPSHOT=550000;
 private final ArrayList<String> webMarks=new ArrayList<>();
 boolean marked(String url){return webMarks.contains(url);}
 boolean toggleWeb(String url) throws IOException {
  RouteGate.absolute(url);
  if(webMarks.remove(url))return false;
  if(webMarks.size()+(isBookmarked(LIVE)?1:0)>=MAX_BOOKMARKS)throw new IOException("Bookmark limit");
  webMarks.add(0,url);return true;
 }
 String[] webBookmarks(){return webMarks.toArray(new String[0]);}
 boolean toggleCurrentBookmark(int route,String url)throws IOException{
  if(route!=LIVE)return toggleBookmark(route);
  if(!RouteGate.knownExample(url))return toggleWeb(url);
  if(!isBookmarked(LIVE)&&webMarks.size()>=MAX_BOOKMARKS)throw new IOException("Bookmark limit");
  return toggleBookmark(LIVE);
 }
 void clearWebBookmarks(){webMarks.clear();}
 int mergeMarks(String[] incoming)throws IOException{
  if(incoming==null||incoming.length>MAX_BOOKMARKS)throw new IOException("Invalid bookmark set");
  ArrayList<String> next=new ArrayList<>(webMarks);boolean addExample=false;
  for(String url:incoming){
   RouteGate.absolute(url);
   if(RouteGate.knownExample(url)){addExample=!isBookmarked(LIVE);continue;}
   if(!next.contains(url))next.add(url);
  }
  if(next.size()+((addExample||isBookmarked(LIVE))?1:0)>MAX_BOOKMARKS)throw new IOException("Too many bookmarks");
  int added=next.size()-webMarks.size();
  if(addExample){toggleBookmark(LIVE);added++;}
  webMarks.clear();webMarks.addAll(next);return added;
 }
 String[] interchangeMarks()throws IOException{
  ArrayList<String> urls=new ArrayList<>(webMarks);
  if(isBookmarked(LIVE))urls.add(RouteGate.EXAMPLE);
  if(urls.size()>MAX_BOOKMARKS)throw new IOException("Too many bookmarks");
  return urls.toArray(new String[0]);
 }
 // Empty means ungrouped. Labels never enter the route-only v1 preferences.
 static String groupLabel(String input){
  if(input==null||input.length()>80)return null;
  String label=java.text.Normalizer.normalize(input,java.text.Normalizer.Form.NFC);
  if(label.isEmpty()||label.codePointCount(0,label.length())>32)return null;
  boolean visible=false;
  for(int i=0;i<label.length();){
   int cp=label.codePointAt(i),kind=Character.getType(cp);
   if(Character.isISOControl(cp)||kind==Character.FORMAT||kind==Character.SURROGATE||
      kind==Character.LINE_SEPARATOR||kind==Character.PARAGRAPH_SEPARATOR||
      kind==Character.UNASSIGNED||cp==0xfffd||cp==0x2800||cp==0x3164||
      cp==0x115f||cp==0x1160||cp==0xffa0)return null;
   if(Character.isWhitespace(cp)||Character.isSpaceChar(cp)){
    if(cp!=' '||i==0||i==label.length()-1)return null;
   }else if(kind!=Character.NON_SPACING_MARK&&kind!=Character.ENCLOSING_MARK&&
            kind!=Character.COMBINING_SPACING_MARK)visible=true;
   i+=Character.charCount(cp);
  }
  return visible?label:null;
 }
 String[] groups(){
  java.util.LinkedHashSet<String> names=new java.util.LinkedHashSet<>();
  for(Tab tab:tabs)if(!tab.group.isEmpty())names.add(tab.group);
  return names.toArray(new String[0]);
 }
 boolean groupCurrent(String name,boolean create){
  String label=groupLabel(name);
  if(label==null||create==java.util.Arrays.asList(groups()).contains(label))return false;
  active().group=label;return true;
 }
 void leaveGroup(){active().group="";}
 boolean changeGroup(String name,boolean dissolve){
  String existing=active().group;
  if(existing.isEmpty())return false;
  String label=dissolve?"":groupLabel(name);
  if(label==null||java.util.Arrays.asList(groups()).contains(label))return false;
  for(Tab t:tabs)if(t.group.equals(existing))t.group=label;
  return true;
 }
 int[] groupOrder(){
  int[] order=new int[tabs.size()];int i=0;
  for(String label:groups())for(int j=0;j<size();j++)if(tab(j).group.equals(label))order[i++]=j;
  for(int j=0;j<size();j++)if(tab(j).group.isEmpty())order[i++]=j;
  return order;
 }
 byte[] snapshot() throws IOException {
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  DataOutputStream out=new DataOutputStream(bytes);
  boolean grouped=groups().length!=0;
  out.writeInt(grouped?0x42425332:0x42425331);out.writeUTF(encode());out.writeByte(webMarks.size());
  for(String url:webMarks)out.writeUTF(url);
  for(Tab tab:tabs){
   // The only transient item allowed in a tab is its active entry.
   boolean skip=tab.current().noStore;
   int count=tab.history.size()-(skip?1:0);
   out.writeByte(skip?Math.max(0,tab.at-1):tab.at);
   out.writeByte(Math.max(1,count));
   if(count==0){out.writeByte(0);out.writeShort(0);}
   for(Entry e:tab.history){
    if(e.noStore)continue;
    out.writeByte(e.route);out.writeShort(clamp(e.scroll));
    if(e.route==LIVE)out.writeUTF(e.url);
   }
  }
  if(grouped)for(Tab tab:tabs)out.writeUTF(tab.group);
  if(bytes.size()>MAX_SNAPSHOT)throw new IOException("Session size");
  return bytes.toByteArray();
 }
 static BrowserState restore(byte[] bytes) throws IOException {
  if(bytes==null||bytes.length>MAX_SNAPSHOT)throw new IOException("Session size");
  DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes));
  int format=in.readInt();
  if(format!=0x42425331&&format!=0x42425332)throw new IOException("Unknown format");
  String local=in.readUTF();BrowserState state=decode(local);
  if(!local.equals(state.encode()))throw new IOException("Local state");
  int marks=in.readUnsignedByte();
  if(marks>MAX_BOOKMARKS)throw new IOException("Bookmarks");
  for(int i=0;i<marks;i++){
   String url=in.readUTF();RouteGate.absolute(url);
   if(state.marked(url))throw new IOException("Duplicate bookmark");
   state.webMarks.add(url);
  }
  for(Tab tab:state.tabs){
   tab.at=in.readUnsignedByte();int count=in.readUnsignedByte();
   if(count>MAX_HISTORY||tab.at>=count)throw new IOException("History");
   tab.history.clear();
   for(int i=0;i<count;i++){
    int route=in.readUnsignedByte(),y=in.readUnsignedShort();
    if(!route(route)||y>MAX_SCROLL)throw new IOException("Entry");
    Entry e=new Entry(route,y);
    if(route==LIVE){e.url=in.readUTF();RouteGate.absolute(e.url);}
    tab.history.add(e);
   }
  }
  if(format==0x42425332){
   for(Tab t:state.tabs){
    int length=in.readUnsignedShort();
    if(length>240||length>in.available())throw new IOException("Group size");
    byte[] encoded=new byte[2+length];encoded[1]=(byte)length;
    in.readFully(encoded,2,length);
    String label=new DataInputStream(new ByteArrayInputStream(encoded)).readUTF();
    if(!label.isEmpty()&&!label.equals(groupLabel(label)))throw new IOException("Group name");
    t.group=label;
   }
   if(state.groups().length==0||!java.util.Arrays.equals(bytes,state.snapshot()))throw new IOException("Group encoding");
  }
  if(in.read()!=-1||!local.equals(state.encode()))throw new IOException("Inconsistent state");
  return state;
 }
}
