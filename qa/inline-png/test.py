"""Run python3 qa/inline-png/test.py HOST_SO [baseline]."""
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
from struct import pack
from zlib import crc32, compress
baseline = len(sys.argv)>2 and sys.argv[2]=='baseline'
def chunk(kind,payload):
    return pack('>I',len(payload))+kind+payload+pack('>I',crc32(kind+payload))
def png(w,h,rgba,extra=b'',level=-1):
    header=chunk(b'IHDR',pack('>IIBBBBB',w,h,8,6 if len(rgba)==4 else 2,0,0,0))
    rows=(bytes([0])+bytes(rgba)*w)*h
    return b'\x89PNG\r\n\x1a\n'+header+extra+chunk(b'IDAT',compress(rows,level))+chunk(b'IEND',b'')
red=(234,19,42,255)
white=(255,255,255,255)
valid=png(2,2,red)
def img(data):
    return '<img src="data:image/png;base64,'+b64encode(data).decode()+'">'
frames={}
broken={}
checks=0
for q in (4,11,12):
    def exercise(label,source,expected,style='width:64px;height:32px'):
        global gen
        gen+=1
        markup='<!doctype html><style>body{margin:0;background:white;height:800px}img{display:block;'+style+'}</style>'+source
        cmd(1,x=160,y=100,q=q,data=markup.encode())
        for y in (0,8,0):
            cmd(2,(label,q,white if baseline else expected,style),scroll=y)
    exercise('missing','<img src="https://example.invalid/missing.png">',white)
    exercise('rgb',img(png(2,2,red[:3])),red)
    exercise('chunks',img(png(2,2,red,chunk(b'IDAT',b'')*62)),white)
    exercise('opaque',img(valid),red)
    exercise('alpha',img(png(2,2,(255,0,0,128))),(255,127,127,255))
    exercise('intrinsic',img(png(64,32,red)),red,'')
    exercise('max',img(png(512,32,red)),red)
    exercise('twice',img(valid)*2,red)
    exercise('width',img(png(513,1,red)),white)
    exercise('height',img(png(1,513,red)),white)
    exercise('pixels',img(png(129,128,red)),white)
    cap=png(16,188,red,level=0)
    too_big=png(25,121,red,level=0)
    assert len(cap)==12288 and len(too_big)==12289
    exercise('exact bytes',img(cap),red)
    exercise('over bytes',img(too_big),white)
    exercise('exact chunks',img(png(2,2,red,chunk(b'IDAT',b'')*61)),red)
    exercise('ancillary',img(png(2,2,red,chunk(b'tEXt',b'label\x00value'))),white)
    exercise('bad rows',img(valid[:33]+chunk(b'IDAT',compress(bytes(70000)))+valid[-12:]),white)
    exercise('animation',img(png(2,2,red,chunk(b'acTL',pack('>II',1,0)))),white)
    exercise('truncated',img(valid[:-4]),white)
    exercise('corrupt',img(valid[:-15]+bytes([valid[-15]^1])+valid[-14:]),white)
    exercise('invalid first',img(b'broken')+img(valid),white)
    exercise('invalid base64','<img src="data:image/png;base64,%%%%">',white)
    exercise('remote','<img src="https://example.invalid/image.png">',white)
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
    global checks
    try:
        op,g,x,y,_,scroll,_,expected=commands[count]
        assert generation==g and seq==count+1
        if op==2:
            label,q,color,style=expected
            pw,ph=160*q//4,100*q//4
            assert fields==4 and meta[:4]==[800,scroll,pw,ph],meta[:4]
            assert size==status==pw*ph*4
            frame=C.string_at(pixels,size)
            def pixel(cx,cy):
                at=4*((cy*q//4)*pw+cx*q//4)
                return tuple(frame[at:at+4])
            for cx,cy in ((10,10),(60,28-scroll)):
                got=pixel(cx,cy)
                if color==white:
                    assert got!=red,(cx,cy,got)
                else:
                    assert all(abs(a-b)<=1 for a,b in zip(got,color)),(cx,cy,got,color)
            if color!=white:
                assert pixel(68,10)==white and pixel(10,36-scroll)!=red
            if not style and not baseline:
                assert pixel(10,36-scroll)==white
            digest=sha256(frame).digest()
            assert frames.setdefault((g,scroll),digest)==digest
            if label=='missing':
                broken[q,scroll]=digest
            if color==white and style and label not in ('twice','invalid first'):
                assert broken[q,scroll]==digest, 'expected unchanged broken-image placeholder'
            if label=='invalid first':
                assert pixel(20,52-scroll)!=red
            checks+=1
        else:
            assert status==fields==size==0
    except BaseException as error:
        errors.append((count,expected,scroll,repr(error)))
    count+=1
    return 0
assert lib.blood_thread_enter() == 0
rc = lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap = lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc == trap == 0 and not errors and count == len(commands), (rc,trap,count,len(errors),errors[:5])
print("PASS Linux host", "baseline" if baseline else "bounded inline PNG", gen, "opens,",checks,"paints, DPR 1 / 2.75 / 3, repeated scroll 0/8/0")
