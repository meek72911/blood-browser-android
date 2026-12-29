"""Linux host only. python3 qa/image-ref/insert.py HOST_SO"""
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
img='<img src="/image.png" width="64" height="64">'
inline='<img src="data:image/png;base64,'+b64encode(valid).decode()+'">'
base='<!doctype html><style>body{margin:0;background:white;height:800px}img{display:block}</style>'
def open_page(body,q):
    global gen
    gen+=1
    cmd(1,x=160,y=100,q=q,data=(base+body).encode())

def paint(q,stage,y=0):
    cmd(2,(q,stage),scroll=y)

cmd(10,-2,g=1,data=valid)
for q in (4,11,12):
    open_page(img+'<div style="height:16px;background:#FF0000"></div>'+img.replace('/image','/next'),q)
    cmd(10,-1,data=valid)
    paint(q,'before')
    cmd(9,b'/image.png')
    for data in bad:
        cmd(10,-1,data=data)
    for k in ('x','y','q','scroll'):
        cmd(10,-1,data=valid,**{k:1})
    cmd(10,-2,data=valid,g=gen+1)
    paint(q,'before')
    cmd(9,b'/image.png')
    paint(q,'before',8)
    cmd(10,data=cap)
    paint(q,'after',8)
    paint(q,'after')
    cmd(9)
    cmd(10,-1,data=png(rgba=(255,0,0,255)))
    paint(q,'after')
    paint(q,'after',8)
    cmd(3)
    cmd(10,-2,data=valid)
    open_page(img,q)
    cmd(9,b'/image.png')
    old=gen
    open_page(img,q)
    cmd(10,-2,data=valid,g=old)
    cmd(10,-1,data=valid)
    cmd(9,b'/image.png')
    paint(q,'before')
    cmd(10,data=valid)
    paint(q,'after')
    gen+=1
    cmd(4)
    cmd(9,-2)
    cmd(10,-2,data=valid,g=gen-1)

for blocked in ('<meta http-equiv="content-security-policy" content="img-src none">'+img,
                img+'<meta http-equiv="x">', '<base href="/a/">'+img,
                inline+img,img+inline,img.replace('width="64"','width="80%"'),
                img.replace('width="64"',''),img.replace('height="64"',''),
                img.replace('src=', 'src="/other.png" src='),'<picture>'+img+'</picture>',
                img.replace('src=','srcset="/alt 1x" src='), img.replace('src=','hidden src=')):
    open_page(blocked,4)
    cmd(9)
    cmd(10,-1,data=valid)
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
            q,stage=expected
            pw,ph=160*q//4,100*q//4
            assert fields==4 and meta[:4]==[800,scroll,pw,ph],meta[:4]
            assert size==status==pw*ph*4
            frame=C.string_at(pixels,size)
            if stage=='before':
                assert frames.setdefault((g,scroll),frame)==frame
            else:
                original=frames[g,scroll]
                expected_frame=bytearray(original)
                row=bytes([22,123,98,255])*(64*q//4)
                for j in range((64-scroll)*q//4):
                    offset=j*pw*4
                    expected_frame[offset:offset+len(row)]=row
                assert original!=frame
                assert expected_frame==frame, next(i for i,(a,b) in enumerate(zip(expected_frame,frame)) if a!=b)
                after_count+=1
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
print('PASS Linux host retained',count,'commands,',sum(c[0]==10 for c in commands),
      'image submissions,',sum(c[0]==10 and c[-1]==0 for c in commands),'accepted,',
      after_count,'exact full-frame RGBA replacements at DPR 1 / 2.75 / 3')
