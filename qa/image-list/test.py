"""Linux host only. python3 qa/image-list/test.py HOST_SO [WIRE_FIXTURE]"""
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

lib = C.CDLL(sys.argv[1])
lib.blood_reader_session_loop.argtypes = [C.POINTER(Transport)]
lib.blood_reader_session_loop.restype = i
commands = []
gen = 0
count = 0
errors = []
def cmd(op, expected=0, x=0, y=0, q=0, scroll=0, data=b'', g=None):
    commands.append((op,gen if g is None else g,x,y,q,scroll,data,expected))


from base64 import b64encode
from zlib import crc32, compress
from struct import pack
def chunk(kind,payload):
    return pack('>I',len(payload))+kind+payload+pack('>I',crc32(kind+payload))
def png(w=2,h=2,rgba=(22,123,98,255),extra=b'',level=-1):
    header=chunk(b'IHDR',pack('>IIBBBBB',w,h,8,6,0,0,0))
    rows=(bytes([0])+bytes(rgba)*w)*h
    return b'\x89PNG\r\n\x1a\n'+header+extra+chunk(b'IDAT',compress(rows,level))+chunk(b'IEND',b'')
valid=png()
cap=png(16,188,level=0)
over=png(25,121,level=0)
assert len(cap)==12288 and len(over)==12289
bad=[b'',b'!',b'not png',valid[:-4],valid+b'x',valid[:-15]+bytes([valid[-15]^1])+valid[-14:],
     png(513,1),png(1,513),png(129,128),over,png(extra=chunk(b'acTL',pack('>II',1,0))),
     png(extra=chunk(b'IDAT',b'')*62),valid[:33]+chunk(b'IDAT',compress(bytes(70000)))+valid[-12:]]
def img(src,attr=''):
    return '<img src="'+src+'" width="64" height="64" '+attr+'>'
base='<!doctype html><style>body{margin:0;background:white;height:800px}img{display:block}</style>'
refs=('https://other.example.org/cross.png','/first.png','second.png','/fourth.png')
page=''.join(map(img,refs))+img('/fifth.png')
def start(body,q=4):
    global gen
    gen+=1
    cmd(1,x=160,y=100,q=q,data=(base+body).encode())
def review(entries=refs):
    cmd(13,entries)
    return len(commands)
def post(t,slot=0,result=0,payload=b'',**kwargs):
    cmd(14,result,x=slot,q=t,data=payload,**kwargs)
def paint(q,slot=0,y=0):
    cmd(2,(q,slot),scroll=y)
cmd(13,-2,g=1)
post(1,1,-2,valid,g=1)
for q in (4,11,12):
    for slot in (1,2,3,4):
        start(page,q)
        scroll=(slot-1)*64
        paint(q,0,scroll)
        paint(q,0,scroll+8)
        # Even src slots rejected by the URL layer are tested as synthetic geometry.
        cmd(9,refs[0].encode())
        t=review()
        cmd(9)
        cmd(10,-1,data=valid)
        for k in ('x','y','q','scroll'):
            cmd(13,-1,**{k:1})
        cmd(13,-1,data=b'?')
        post(t,slot,-2,valid,g=gen+1)
        post(t,slot,-1,valid,y=1)
        post(t,slot,-1,valid,scroll=1)
        post(t,5,-1,valid)
        post(0,slot,-1,valid)
        post(t,slot,-1)
        post(t,0,-1,valid)
        post(t)
        post(t,slot,-2,valid)
        old=review()
        t=review()
        post(old,slot,-2,valid)
        post(old,0,-2)
        post(t,slot,-1,b'malformed')
        post(t,slot,-2,valid)
        cmd(10,-1,data=valid)
        paint(q,0,scroll)
        t=review()
        post(t,slot,0,cap)
        paint(q,slot,scroll)
        paint(q,slot,scroll+8)
        paint(q,slot,scroll)
        cmd(13)
        post(t,slot,-2,valid)
        cmd(9)
        cmd(10,-1,data=valid)
        cmd(3)
        post(t,slot,-2,valid)
for payload in bad:
    start(page)
    t=review()
    post(t,3,-1,payload)
    if 0<len(payload)<=12288:
        post(t,3,-2,valid)
start(page)
t=review()
start(page)
post(t,3,-2,valid)
old=review()
gen+=1
cmd(4)
post(old,3,-2,valid)
for tail in ['<meta http-equiv="content-security-policy" content="img-src none">',
             '<base href="/other/">','<picture></picture>','<source>',
             img('/hidden.png','srcset="x 1x"'),img('data:image/png;base64,'+b64encode(valid).decode()),
             img('/bad','crossorigin'),img('/bad','src="/duplicate"')]:
    start(page+tail)
    cmd(13)
for attr in ('hidden','style="visibility:hidden"','style="display:none"','style="opacity:0"',
             'style="position:fixed"','style="pointer-events:none"','onerror="x"'):
    start(img('/skip',attr)+img('/yes')+img('/also'))
    t=review(('/yes','/also'))
    post(t,3,-1,valid)
    post(t)
start(img('x'*2047)+img('y')+img('z'))
t=review(('x'*2047,'y'))
post(t,3,-1,valid)
post(t)
start(img('x'*2048)+img('y'))
t=review(('x'*2048,))
post(t,2,-1,valid)
post(t)
start(img('x'*2049)+img('y'))
t=review(('y',))
post(t)
start(img('/first.png')+'<div id="panel">A</div>')
t=review(('/first.png',))
cmd(11,-1,x=5,data=b'panelUpdated')
post(t)
cmd(11,x=5,data=b'panelUpdated')
cmd(5)
frames={}
after_count=0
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
    global after_count
    try:
        op,g,x,y,_,scroll,_,expected=commands[count]
        assert generation==g and seq==count+1
        if op==2:
            q,slot=expected
            pw,ph=160*q//4,100*q//4
            assert fields==4 and meta[:4]==[800,scroll,pw,ph],meta[:4]
            assert size==status==pw*ph*4
            frame=C.string_at(pixels,size)
            if not slot:
                assert frames.setdefault((g,scroll),frame)==frame
            else:
                before=frames[g,scroll]
                exact=bytearray(before)
                row=bytes([22,123,98,255])*(64*q//4)
                for j in range((slot*64-scroll)*q//4):
                    offset=j*pw*4
                    exact[offset:offset+len(row)]=row
                assert before!=frame and exact==frame
                after_count+=1
        elif isinstance(expected,tuple):
            sizes=[len(s.encode()) for s in expected]+[0]*(4-len(expected))
            assert fields==4 and meta[:4]==sizes,meta[:4]
            assert size==status==sum(sizes)
            wire=C.string_at(pixels,size)
            assert wire==''.join(expected).encode()
            if len(sys.argv)>2 and g==1:
                with open(sys.argv[2],'wb') as f:
                    f.write(pack('>IIII',*meta[:4])+wire+b'\n'+(base+page).encode())
        elif isinstance(expected,bytes):
            assert fields==4 and meta[:4]==[0,0,0,0]
            assert size==status==len(expected)
            assert C.string_at(pixels,size)==expected
        else:
            assert size==fields==0 and status==expected
    except BaseException as error:
        errors.append((count,op,g,scroll,status,size,repr(error)))
    count+=1
    return 0
assert lib.blood_thread_enter() == 0
rc = lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap = lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc == trap == 0 and not errors and count == len(commands), (rc,trap,count,len(errors),errors[:10])
print('PASS host',count,'commands',sum(c[0]==13 for c in commands),'list queries',
      sum(c[0]==14 for c in commands),'slot operations',after_count,'exact post-insertion frames at 1, 2.75 and 3 DPR')
