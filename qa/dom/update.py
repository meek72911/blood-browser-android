"""Linux host only. python3 qa/dom/update.py HOST_SO qa/device/page.html"""
from pathlib import Path
import ctypes as C
from hashlib import sha256
import sys
if not __debug__:
    raise RuntimeError("Enable assertions")

p, n, i, u, l = C.c_void_p, C.c_size_t, C.c_int32, C.c_uint32, C.c_uint64
read = C.CFUNCTYPE(i, p, C.POINTER(l), n, p, n)
reply = C.CFUNCTYPE(i, p, l, l, i, C.POINTER(u), n, p, n)

class Transport(C.Structure):
    _fields_ = [('ctx',p), ('next',read), ('reply',reply)]

if len(sys.argv) not in (3,4):raise ValueError("Expected library, HTML, optional batch or --references")
lib = C.CDLL(sys.argv[1])
lib.blood_reader_session_loop.argtypes = [C.POINTER(Transport)]
lib.blood_reader_session_loop.restype = i
commands = []
gen = 0
count = 0
errors = []
def cmd(op, expected=0, x=0, y=0, q=0, scroll=0, data=b'', g=None):
    commands.append((op,gen if g is None else g,x,y,q,scroll,data,expected))


# This suite exercises generic unframed op11. The exact local page now requires
# a matching hit, read and paint. See qa/interaction/native.py for that path.
page=Path(sys.argv[2]).read_bytes()+b'\n'
batch=None
if len(sys.argv)==4 and sys.argv[3]!='--references':
    import json
    empty,batch,query=json.loads(Path(sys.argv[3]).read_text())
    assert empty==[] and len(batch)==2
    assert query==[["panel","","Result · C++ पुणे"]]
    for key,token,text in batch:
        assert key=="panel" and len(token.encode())<=64 and len(text.encode())<=2048
target='Updated · पुणे'.encode()
assert page.count(b'>Ready</div>')==1
after=page.replace(b'id="panel" aria',b'id="panel" class="expanded" aria').replace(b'>Ready</div>',b'>'+target+b'</div>')
queued=page.replace(b'>Ready</div>',b'>Queued</div>')
configs={}
opened=0
pairs={}
ink={}
writes=0

def new(doc,q=4,h=240):
    global gen,opened
    gen+=1
    opened+=1
    configs[gen]=(q,h)
    cmd(1,x=393,y=h,q=q,data=doc)
def change(text=target,key=b'panel',cls=b'expanded',rc=0,which=None):
    cmd(11,rc,x=len(key),y=len(cls),data=key+cls+text,g=which)
def paint(name,y=0):
    cmd(2,name,scroll=y)
def panel_rows(frame,pw,ph,q):
    x=(300*q)//4
    color=bytes([215,237,235,255])
    rows=[y for y in range(ph) if frame[4*(pw*y+x):4*(pw*y+x)+4]==color]
    assert rows and rows[-1]-rows[0]+1==len(rows)
    return rows[0],len(rows)

change(rc=-2,which=1)
for scale in (4,11,12):
    new(page,scale,420)
    paint('ready')
    change(rc=-2,which=gen+1)
    for key in (b'',b'a'*65,b'panel ',b'Panel',b'update',b'q',b'lookup',b'panel\x00'):
        change(key=key,rc=-1)
    for cls in (b'bad class',b'c'*65,b'x.y',b'\xc3\xa9'):
        change(cls=cls,rc=-1)
    for text in (b't'*2049,b'\xed\xa0\x80',b'\xff',b'\xf0\x9f',b'\xc0\xaf',b'\x00',b'\x01',b'\x7f'):
        change(text=text,rc=-1)
    cmd(11,-1,x=5,y=1,data=b'panel')
    cmd(11,-1,x=5,y=0,q=1,data=b'panel')
    cmd(11,-1,x=5,y=0,scroll=1,data=b'panel')
    paint('ready')
    if batch is None:
        change(b'Queued',cls=b'')
        paint('queued')
        change()
        paint('updated')
    else:
        for (key,token,text),snapshot in zip(batch,('queued','updated')):
            change(text.encode(),key.encode(),token.encode())
            paint(snapshot)
    change()
    paint('updated')
    change(rc=-2,which=gen+1)
    paint('updated')
    old=gen
    new(after,scale,420)
    paint('updated')
    change(rc=-2,which=old)
    paint('updated')
    new(queued,scale,420)
    paint('queued')
    new(page,scale,420)
    paint('ready')
    change()
    paint('updated')
    new(page,scale,120)
    paint('short-ready')
    change()
    paint('short-updated')
    paint('scrolled',16384)
    new(after,scale,120)
    paint('short-updated')
    paint('scrolled',16384)
    cmd(3)
    change(rc=-2)

prefix=b'<!doctype html><style>body{margin:0}.huge{height:19000px}.prior.expanded{background:#203040}</style>'
simple=b'<div id=panel class=prior>Ready</div>'
new(prefix+simple)
paint('prior')
change(cls=b'huge',rc=-4)
paint('prior')
change(text=b'<b>literal</b> & <script>no()</script>')
paint('literal')
new(prefix+b'<div id=panel class="prior expanded">&lt;b&gt;literal&lt;/b&gt; &amp; &lt;script&gt;no()&lt;/script&gt;</div>')
paint('literal')
new(prefix+b'<span id=panel></span>')
paint('empty')
change(cls=b'huge',text=b'')
change(cls=b'',text=b'Hello')
paint('hello')
change(cls=b'',text=b'')
paint('empty')
new(prefix+b'<span id=panel>Hello</span>')
paint('hello')
new(prefix+b'<p id=panel>Value</p>')
change(cls=b'',text=b'x'*2048)
for doc in (simple+simple, b'<div id=panel ID=x>X</div>',b'<p id=panel class=x CLASS=y>X</p>',
            b'<div id=panel><span>X</span></div>',b'<main id=panel>X</main>',b'<a href="/"><span id=panel>X</span></a>',
            b'<script id=panel>let x=0</script>',b'<style id=panel>body{color:red}</style>',
            b'<div contenteditable id=panel>X</div>',b'<div id=panel onclick="noop()">X</div>',
            b'<form><p id=panel>value</p></form>',b'<div id=panel>one<!--x-->two</div>'):
    new(prefix+doc)
    change(rc=-1)
new(prefix+b'<img src="/image.png" width=64 height=64>'+simple)
cmd(9,b'/image.png')
change(rc=-1)
new(prefix+simple)
for i in range(32):
    change(cls=b'',text=('test '+str(i)).encode())
paint('limit')
change(rc=-1)
paint('limit')
gen+=1
cmd(4)
change(rc=-2)
static_reference=len(sys.argv)>3 and sys.argv[3]=='--references'
if static_reference:
    commands.clear()
    configs.clear()
    gen=opened=0
    for scale in (4,11,12):
        new(page,scale,420)
        paint('ready')
        new(after,scale,420)
        paint('updated')
        new(queued,scale,420)
        paint('queued')
        new(page,scale,120)
        paint('short-ready')
        new(after,scale,120)
        paint('short-updated')
cmd(5)
@read
def take(ctx, header, fields, html, capacity):
    try:
        op,g,x,y,q,scroll,data,_ = commands[count]
        assert fields == 9 and len(data) <= capacity
        for pos, value in enumerate([1,op,g,count+1,x,y,q,scroll,len(data)]):
            header[pos] = value
        if data:
            C.memmove(html,data,len(data))
        return 1
    except BaseException as error:
        errors.append(repr(error))
        return -1

@reply
def complete(ctx, generation, seq, status, meta, fields, pixels, size):

    global count
    global writes
    try:
        op,g,x,y,_,scroll,_,expected=commands[count]
        assert generation==g and seq==count+1
        if op==2:
            q,h=configs[g]
            pw,ph=(393*q+3)//4,(h*q+3)//4
            assert fields==4 and meta[2:4]==[pw,ph] and meta[0]>=h
            assert meta[1]==min(scroll,meta[0]-h)
            assert size==status==pw*ph*4
            frame=C.string_at(pixels,size)
            ident=(q,h,expected)
            result=(meta[:4],sha256(frame).hexdigest())
            assert pairs.setdefault(ident,result)==result,(ident,result)
            if expected in ('ready','updated'):
                ink[q,expected]=panel_rows(frame,pw,ph,q)
        elif op==9:
            assert fields==4 and meta[:4]==[0,0,0,0] and status==size==len(expected)
            assert C.string_at(pixels,size)==expected
        else:
            assert size==fields==0 and status==expected
            if op==11 and status==0:
                writes+=1
    except BaseException as error:
        errors.append((count,op,g,scroll,expected,status,size,repr(error)))
    count+=1
    return 0
assert lib.blood_thread_enter() == 0
rc = lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap = lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc == trap == 0 and not errors and count == len(commands), (rc,trap,count,len(errors),errors[:10])
for q in (4,11,12):
    first,short=ink[q,'ready']
    top,tall=ink[q,'updated']
    assert first==top and tall-short==64*q//4,(first,top,short,tall)
    heights=[pairs[q,120,key][0][0] for key in ('short-ready','short-updated')]
    assert heights[1]-heights[0]==64,heights
    hashes=[pairs[q,420,key][1] for key in ('ready','queued','updated')]
    assert len(set(hashes))==3
    print('DPR',q/4,'panel height in pixels',short,'->',tall,'page height CSS',*heights)
    print('Frame SHA256 Ready / Queued / Updated',*hashes)
if static_reference:
    print('PASS static references',opened,'opens')
    sys.exit(0)
assert pairs[4,240,'prior']!=pairs[4,240,'literal']
assert pairs[4,240,'empty']!=pairs[4,240,'hello']
print('Fixture SHA256',sha256(page).hexdigest())
print('PASS Linux host',count,'commands,',opened,'opens,',writes,'mutations,',
      sum(c[0]==11 for c in commands)-writes,'rejections,',sum(c[0]==2 for c in commands),'paints')
