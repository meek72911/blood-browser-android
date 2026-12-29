package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
final class Pages {
    static final String[] URLS = {"blood://home","blood://article","blood://gallery"};
    static final String[] TITLES={"Home","Article","Gallery"};
    static final int MAX_PIXELS=1048576;
    static int index(String raw) {
        if(raw==null)return -1;
        String s=raw.trim();
        for(int i=0;i<URLS.length;i++) if(URLS[i].equalsIgnoreCase(s))return i;
        return -1;
    }
    // A document, not a second set of buttons. All actions live in Android chrome.
    private static String home() {
        return "<!doctype html><html lang='en'><head><meta charset='utf-8'><title>Home</title><style>"
            + "body{margin:0;background:#f8f3e9;color:#1a2829;font:17px/1.48 sans-serif;}"
            + "main{padding:32px 26px 38px;}h1,h2,p{margin:0;}h1{font-size:58px;line-height:1.1;}"
            + "h1 span{color:#d6462b;}h2{font-size:22px;line-height:1.25;margin:6px 0 8px;}"
            + "p{color:#394c4c;}.lead{margin:14px 0 26px;font-size:19px;color:#1a2829;}"
            + "b{color:#0d5755;}.label{color:#a03320;font-size:12px;font-weight:bold;letter-spacing:2px;}"
            + "section{padding:20px 0 22px;border-bottom:1px solid #cecbbf;}"
            + ".sky{height:122px;position:relative;overflow:hidden;background:#e8ddc7;}"
            + ".sun{position:absolute;width:86px;height:86px;border-radius:43px;background:#dd4b2c;right:15%;top:16px;}"
            + ".hill{position:absolute;border-radius:50%;width:112%;height:133px;top:57px;left:-47%;background:#428582;}"
            + ".near{top:69px;left:23%;background:#105655;}.shore{top:95px;left:-26%;background:#1a3030;}"
            + "footer{font-size:15px;padding-top:20px;color:#48605d;}"
            + "</style></head><body><main><h1>Blood<span>.</span></h1>"
            + "<p class='lead'>Type a web address or search words in the bar above, then tap <b>Go</b>.</p>"
            + "<div class='sky' aria-hidden='true'><div class='sun'></div><div class='hill'></div>"
            + "<div class='hill near'></div><div class='hill shore'></div></div>"
            + "<section><div class='label'>01 / BROWSE</div><h2>Follow a link</h2>"
            + "<p>On a web page, tap <b>Links</b> to see available destinations. Choose one to open here or in a new tab.</p></section>"
            + "<section><div class='label'>02 / SEARCH</div><h2>Look up a site by name</h2>"
            + "<p>To search DuckDuckGo for a domain instead of opening it, type <b>search: example.org</b> in the address bar.</p></section>"
            + "<section><div class='label'>03 / PRIVACY</div><h2>Keep tabs separate</h2>"
            + "<p>Choose <b>Open private tabs</b> in the menu. Closing private tabs clears their history. Sites can still see your visits.</p></section>"
            + "<footer>Blood reads static pages over HTTPS. Sites that need JavaScript may appear incomplete.</footer>"
            + "</main></body></html>";
    }
    static String html(int id) {
        if(id<0||id>=URLS.length) throw new IllegalArgumentException();
        if(id==0)return home();
        String common="<!doctype html><html><head><meta charset='utf-8'><title>"+TITLES[id]+"</title><style>body{margin:0;background:#f7f0e5;color:#172223;font-family:sans-serif;font-size:18px;line-height:1.5;} .wrap{padding:24px;} h1{font-size:34px;margin:8px 0;} h2{font-size:25px;} p{margin:14px 0;} .tag{font-size:12px;color:#9f3826;font-weight:bold;} .card{background:#fffaf1;border:1px solid #c9bfb0;border-radius:12px;padding:18px;margin:16px 0;} .bar{height:10px;background:#e35a48;} .ink{background:#182526;color:#ffffff;padding:20px;margin:16px 0;} .tile{height:164px;margin:12px 0;border-radius:8px;padding:16px;color:white;}</style></head><body><div class='bar'></div><div class='wrap'>";
        String content;
        if(id==1){StringBuilder s=new StringBuilder("<p class='tag'>THE FIELD NOTES / 01</p><h1>A quiet page, rendered in Blood.</h1><p>A long reading fixture demonstrates real document layout and scrolling, not one static bitmap.</p>");for(int n=1;n<=8;n++)s.append("<div class='card'><p class='tag'>SECTION "+n+"</p><h2>From source to pixels</h2><p>HTML is parsed into a document. CSS describes text, spacing and color. Layout computes the positions of every box. Painting converts them into the visible viewport.</p><p>Scroll to see subsequent sections, and return to the top using Reload.</p></div>");content=s.toString();}
        else content="<p class='tag'>COLOR STUDY / 03</p><h1>Gallery</h1><p>These are actual CSS blocks. The renderer is painting shape, background, borders and typography from the document.</p><div class='tile' style='background:#a94233'><h2>01 / Vermilion</h2><p>Warm signal</p></div><div class='tile' style='background:#345c59'><h2>02 / Deep teal</h2><p>Cool study</p></div><div class='tile' style='background:#1e303a'><h2>03 / Midnight</h2><p>Dark field</p></div><div class='tile' style='background:#684f7d'><h2>04 / Iris</h2><p>Soft contrast</p></div>";
        return common+content+"</div></body></html>";
    }
    static byte[] bytes(int id){return html(id).getBytes(StandardCharsets.UTF_8);}
    static int[] viewport(int w,int h) {
        if(w<1||h<1)return new int[]{0,0};
        double scale=Math.min(1,Math.min(1080.0/w,Math.min(1920.0/h,Math.sqrt((double)MAX_PIXELS/((double)w*h)))));
        return new int[]{Math.max(1,(int)(w*scale)),Math.max(1,(int)(h*scale))};
    }
}
