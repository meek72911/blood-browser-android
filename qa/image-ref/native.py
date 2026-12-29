"""Linux synthetic discovery smoke. python3 qa/image-ref/native.py HOST_SO"""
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


frames={}
docs={}
opened=0
def image(src='/image.png',attr=''):
    return "<img width='64' height='64' src='"+src+"' "+attr+">"

def page(body,expected=0,scale=4):
    global gen,opened
    gen+=1
    opened+=1
    docs[gen]=body[:110]
    cmd(1,x=320,y=240,q=scale,data=('<!doctype html>'+body).encode())
    cmd(9,expected)

cmd(9,-2,g=1)
for q in (4,11,12):
    page(image(),b'/image.png',q)
    cmd(2,'paint')
    cmd(9,b'/image.png')
    cmd(9,-2,g=gen+1)
    for k in ('x','y','q','scroll'):
        cmd(9,-1,**{k:1})
    cmd(9,-1,data=b'x')
    cmd(2,'paint')
    cmd(3)
    cmd(9,-2)
    page('<img src="/bare.png">',0,q)
    page('<style>img{display:block;width:48px;height:48px}</style><img src="index.png">',0,q)
    page(image('/first.png')+image('/second.png'),b'/first.png',q)
    page(image('/hidden.png','hidden')+image(),b'/image.png',q)
    page(image('data:image/png;base64,AAAA')+image(),0,q)
    page(image('https://example.invalid/पुणे.png?v=1&amp;part=2'),'https://example.invalid/पुणे.png?v=1&part=2'.encode(),q)
    page('<form role="search" action="/find"><input type="search" name="q"></form>'+image(),b'/image.png',q)
    cmd(8,b'/findq')
    cmd(9,b'/image.png')
    gen+=1
    cmd(4)
    cmd(9,-2)
for url in ('../pic.png','./a/b.png','https://example.invalid/logo.png','/a%20b.png','/पुणे.png','/'+'x'*2047,'é'*1024):
    page(image(url),url.encode())
for url in ('','?q=path','//example.invalid/a.png','javascript:noop','http://example.invalid/','data:,ok','blob:abc',
            'file:///tmp/file','https:/img','https://','https:///foo','https://u@example.invalid/x','https://x.invalid:443/a',
            'https://%2Fhost/a','/a.png#part','/a\\b','/a b','/a&#10;b','/a&#127;b','/'+'x'*2048,'é'*1025):
    page(image(url))
for attr in ('srcset="b.png 1x"','srcset=""','sizes="10px"','href="/alt"','xlink:href="a"','data-src="b"','data-srcset="b"',
             'usemap="#a"','ismap','referrerpolicy="origin"','crossorigin','attributionsrc','onerror="noop()"',
             'aria-hidden="true"','hidden','inert','style="display:none"','style="opacity:0"','style="visibility:hidden"',
             'style="position:fixed"','style="width:1px;height:1px"','style="width:0;padding:12px"'):
    page(image(attr=attr))
for body in (
    '<base href="/else/">'+image(),image()+'<base href="/else/">',
    '<picture>'+image()+'</picture>', image()+'<picture><source src="a"></picture>',
    image()+image('/other.png','srcset="b.png"'),image()+image('/x.png','href="b.png"'),
    '<a href="/other">'+image()+'</a>','<div hidden>'+image()+'</div>',
    '<div style="display:none">'+image()+'</div>','<div style="opacity:0">'+image()+'</div>',
    '<div style="overflow:hidden">'+image()+'</div>','<div aria-hidden="true">'+image()+'</div>',
    '<meta http-equiv="Content-Security-Policy" content="img-src none">'+image(),
    image()+'<meta HTTP-EQUIV="refresh" content="0">',image()+image('DATA:image/png;base64,AAAA'),
    image(attr='src="/other.png"'),image(attr='SRC="/other.png"'),image(attr='width=64'),image(attr='height=80'),
    '<img src="/only.png" width="64">','<img src="/only.png" height="64">',
    '<img src="/only.png" width="64%" height="64">',image(attr='style="width:25%"'),
    image(attr='style="width:auto"'),image(attr='style="height:80px"'),
    '<p>No image</p>', '<img alt="missing">'):
    page(body)
page(image(),b'/image.png')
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
    try:
        op,g,x,y,q,scroll,_,expected = commands[count]
        assert generation == g and seq == count+1
        if expected=="paint":
            assert fields==4 and size==status==4*meta[2]*meta[3] and 0<size<=12000000
            frame=(meta[:4],sha256(C.string_at(pixels,size)).digest())
            assert frames.setdefault(g,frame)==frame
        elif isinstance(expected,bytes):
            assert fields == 4 and meta[:4] == ([5,1,0,0] if op == 8 else [0,0,0,0])
            assert size == status == len(expected)
            payload = C.string_at(pixels,size)
            assert payload == expected, payload
        else:
            assert size == fields == 0 and status == expected
    except BaseException as error:
        errors.append((count,op,g,x,y,scroll,status,size,docs.get(g),repr(error)))
    count += 1
    return 0

assert lib.blood_thread_enter() == 0
rc = lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap = lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc == trap == 0 and not errors and count == len(commands), (rc,trap,count,len(errors),errors[:10])
print("PASS Linux host retained", count, "commands,", opened, "opens,", sum(c[0]==9 for c in commands),
      "image queries,", sum(c[0]==9 and isinstance(c[-1],bytes) for c in commands),
      "exact image replies,", len(frames),"unchanged paint pairs")
