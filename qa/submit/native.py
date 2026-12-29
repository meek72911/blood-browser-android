"""Linux-only synthetic submit-hit checks. No browser network or script execution."""
import sys,ctypes as C
from pathlib import Path
from hashlib import sha256
if not __debug__:raise RuntimeError("Run without -O")
lib=C.CDLL(sys.argv[1])
p,n,i,u,l=C.c_void_p,C.c_size_t,C.c_int32,C.c_uint32,C.c_uint64
read=C.CFUNCTYPE(i,p,C.POINTER(l),n,p,n)
reply=C.CFUNCTYPE(i,p,l,l,i,C.POINTER(u),n,p,n)
class Transport(C.Structure):_fields_=[('ctx',p),('next',read),('done',reply)]
lib.blood_reader_session_loop.argtypes=[C.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
doc=0
seq=2**35
cmds=[]
samples={}
style='<!doctype html><style>body{margin:0;height:860px}input{display:block;width:128px;height:32px}button{display:block;width:120px;height:40px}</style><div style="height:72px"></div>'
form='<form role="search" action="/find" method="get"><input type="search" name="q"><button type="submit">Search</button></form>'
fixture=Path(__file__).with_name('search.html').read_bytes()
def command(op,want=0,x=0,y=0,q=0,scroll=0,data=b'',gen=None):
    global seq
    seq+=1
    cmds.append(([1,op,doc if gen is None else gen,seq,x,y,q,scroll,len(data)],data,want))
    return seq
def open_page(html=form,q=4):
    global doc
    doc+=1
    command(1,x=393,y=224,q=q,data=html if isinstance(html,bytes) else (style+html).encode())
def paint(scroll=0):return command(2,"paint",scroll=scroll)
def tap(serial,want=0,x=30,y=124,scroll=0,**kw):
    return command(16,want,x=x,y=y,q=serial,scroll=scroll,**kw)
def discover(serial,kind):
    for y in range(4,160,8):
        for x in range(4,390,8):tap(serial,('probe',kind),x=x,y=y)
expected=('/find','q')
tap(1,-2)
for q in (4,11,12):
    open_page(q=q)
    tap(seq)
    first=paint()
    if q==4:discover(first,'block')
    tap(first,expected)
    tap(first,x=0,y=0)
    tap(first,x=16,y=84)
    tap(first,x=380)
    tap(first,-1,x=393)
    tap(first,-1,y=224)
    tap(first,-1,scroll=860)
    tap(first,-1,data=b'X')
    tap(0,-1)
    tap(first&0xffffffff)
    tap(first,-2,gen=doc+1)
    tap(first,scroll=1)
    command(12,x=30,y=124,q=first)
    command(6,x=30,y=124)
    command(8,expected)
    second=paint()
    tap(first)
    tap(second,expected)
    lower=paint(40)
    tap(second,y=84,scroll=40)
    tap(lower,y=84)
    tap(lower,expected,y=84,scroll=40)
    clipped=paint(118)
    tap(clipped,y=8,scroll=118)
    paint(0)
    command(3)
    tap(lower,-2)
    open_page(fixture,q)
    f=paint()
    discover(f,'device'+str(q))
    command(8,expected)
    paint()
    old=doc
    doc+=1
    command(4)
    tap(f,-2,gen=old)
for good,answer in [(form.replace('type="search"','type="text"'),expected),
        (form.replace(' type="submit"',''),expected),
        (form.replace('type="submit"','id="lookup"'),expected),
        (form.replace('name="q"','name="term" value="DO_NOT_EMIT"'),('/find','term')),
        (form.replace('/find',''),('','q')),
        (form.replace('type="submit"','id="submit_me" type="SUBMIT"'),expected),
        (form.replace('/find','/'+'x'*2046),('/'+'x'*2046,'q'))]:
    open_page(good);tap(paint(),answer)
bad=[form+form,form+'<input type="password">',form+'<button type="submit">More</button>',
     '<base href="/else">'+form,form.replace('/find','/'+'x'*2047),form.replace('/find','http://example.org'),
     form.replace('/find','/find?secret=a'),form.replace('method="get"','method="post"'),
     form.replace('method="get"','method="get" method="post"'),form.replace('action=', 'action="/evil" action='),
     form.replace('<input','<form method="post"><input'),form.replace('</form>',''),form.replace('</button>',''),
     form.replace('type="search"','type="password"'),form.replace('type="search"','type="hidden"'),
     form.replace('type="search"',''),form.replace('name="q"','name="password"'),
     form.replace('type="submit"','type="reset"'),form.replace('type="submit"','type="button"'),
     form.replace('type="submit"','type'),form.replace('type="submit"','type=""'),
     form.replace('type="submit"','type="invalid"'),form.replace('Search','<em>Search</em>'),form.replace('Search',' '),
     form.replace('type="submit"','type="submit" type="reset"'),form.replace('<button','<button name="other"'),
     form.replace('<button','<button formaction="/other"'),form.replace('<button','<button formmethod="post"'),
     form.replace('<button','<button onclick="x()"'),form.replace('<button','<button form="foreign"'),
     form.replace('<input','<input disabled'),form.replace('<input','<input readonly'),form.replace('<input','<input hidden'),
     form.replace('<input','<input style="opacity:0"'),form.replace('<form','<form hidden'),
     form.replace('<form','<form target="_blank"'),form.replace('<form','<form onsubmit="x()"'),
     form.replace('<form','<form enctype="text/plain"'),form.replace('<form','<form autocomplete="custom"'),
     form+'<div style="position:absolute;left:0;top:104px;width:64px;height:40px;background:red"></div>']
for attr in ['hidden','disabled','inert','aria-disabled="true"','aria-hidden="true"','style="visibility:hidden"',
             'style="pointer-events:none"','style="opacity:0"','style="color:transparent"',
             'style="display:none"','style="position:fixed"','style="transform:translateX(1px)"']:
    bad.append(form.replace('<button','<button '+attr))
implicit=form.replace(' type="submit"','')
for attr in ['form="elsewhere"','formmethod="post"','formaction="/other"','formenctype="text/plain"',
             'name="q"','value="ignored"','disabled','onclick="x()"','command="test"','commandfor="outer"',
             'popovertarget="thing"','id=""','aria-disabled="false"','type=" "',
             'type="SUBMIT" type="submit"','type="" type="submit"','type type="submit"',
             'style="pointer-events:none"','style="opacity:0"','hidden']:
    bad.append(implicit.replace('<button','<button '+attr))
bad.extend([implicit.replace('method="get"','method="post"'),
            implicit.replace('type="search"','type="password"'),
            implicit.replace('name="q"','name="secret"'),implicit+implicit,
            implicit.replace('Search','<b>Search</b>'),implicit.replace('Search',' '),
            implicit.replace('</form>','<button>Again</button></form>'),
            implicit.replace('action=', 'action="/other" action=')])
for html in bad:
    open_page(html);tap(paint())
for scale in (4,11,12):
    open_page(implicit,scale)
    current=paint()
    command(12,x=30,y=124,q=current)
    command(6,x=30,y=124)
    tap(current,expected)
    tap(current,x=50,y=84)
    next_frame=paint(40)
    tap(current,y=84,scroll=40)
    tap(next_frame,y=84,scroll=0)
    tap(next_frame,expected,y=84,scroll=40)
    command(3)
    tap(next_frame,-2)
command(5)
frames_only=len(sys.argv)==3 and sys.argv[2]=='--frames'
if frames_only:cmds=[row for row in cmds if row[0][1]!=16]
digest=sha256()
count=paints=hits=0
errors=[]
frames={}
@read
def next_cmd(ctx,h,fields,buf,capacity):
    try:
        header,data,want=cmds[count]
        assert fields==9 and len(data)<=capacity
        for j,v in enumerate(header):h[j]=v
        if data:C.memmove(buf,data,len(data))
        return 1
    except BaseException as e:errors.append(repr(e));return -1
@reply
def complete(ctx,g,s,status,meta,words,buf,length):
    global count,paints,hits
    h,_,want=cmds[count]
    try:
        assert [g,s]==h[2:4]
        if want=='paint':
            assert words==4 and length==status==4*meta[2]*meta[3] and meta[1]==h[7]
            signature=(meta[:4],sha256(C.string_at(buf,length)).digest())
            assert frames.setdefault((g,h[7]),signature)==signature
            digest.update(str(signature[0]).encode())
            digest.update(signature[1])
            paints+=1
        else:
            if isinstance(want,tuple) and want[0]=='probe':
                if status>0:
                    samples.setdefault(want[1],[]).append((h[4],h[5]))
                    want=expected
                else:want=0
            if isinstance(want,tuple):
                raw=''.join(want).encode()
                assert words==4 and meta[:4]==[len(want[0].encode()),len(want[1].encode()),0,0]
                assert length==status==len(raw) and C.string_at(buf,length)==raw
                if h[1]==16:hits+=1
            else:assert want==status and not length and not words
    except BaseException as e:errors.append((count,h[1:8],want if not isinstance(want,tuple) or len(want[0])<80 else 'large',status,repr(e)))
    count+=1
    return 0
assert lib.blood_thread_enter()==0
rc=lib.blood_reader_session_loop(C.byref(Transport(None,next_cmd,complete)))
trap=lib.blood_last_trap_code()
lib.blood_thread_leave()
for name,points in samples.items():print('Hit grid',name,'first',points[0],'last',points[-1],'count',len(points))
assert rc==trap==0 and not errors and count==len(cmds),(rc,trap,count,len(errors),errors[:16])
if frames_only:
    print('PASS',paints,'paints',digest.hexdigest())
    sys.exit(0)
assert (220,68) in samples['device4']
assert samples['device4']==samples['device11']==samples['device12']
print('PASS',count,'replies',hits,'submit hits',paints,'paints',len(bad),'negative documents')
