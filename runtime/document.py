from pathlib import Path
import hashlib,json
root=Path(__file__).resolve().parent
def source(name,digest):
    data=(root/name).read_bytes()
    if hashlib.sha256(data).hexdigest()!=digest: raise ValueError(name)
    return data.decode()
page=source("page.html","be438816ded2367568dd61442e9e6157ac1046519353386475dbce9ab32ef363")
bridge=source("snapshot.js","2b17eff28019a7f04363a7389649df12a2713fed5a35fbd13b24fe7059c54fb8")
script=page.split("<script>")[1].split("</script>")[0]
# The only accepted bytes are the initial two retained nodes. Never interpolate caller strings.
program="""(()=>{
const model=(%s)([["update","Update",""],["panel","Ready",""]],"https://example.org/page.html");
const {document,location,URL}=model;
%s
return model.click('update');
})()"""%(bridge,script)
dest=root.parent/'src/io/meek/bloodreader/LocalDocument.java'
code="""package io.meek.bloodreader;

// Generated from the pinned local page by runtime/document.py.
final class LocalDocument {
    static final String HTML = %s;
    static final String PROGRAM = %s;
    private LocalDocument() {}
}
"""%(json.dumps(page,ensure_ascii=False),json.dumps(program,ensure_ascii=False))
if dest.exists():
    if dest.read_text()!=code:raise ValueError("Local document drift")
else:dest.write_text(code)

