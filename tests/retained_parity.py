"""Compare native session and A1 on identical documents. Run from project root after PageTest.
Wall times include output into an already allocated destination. No Binder, GPU, Java or display."""
import ctypes as C
from pathlib import Path
from hashlib import sha256
from time import perf_counter_ns
from math import ceil
import sys

session, original = [C.CDLL(p) for p in sys.argv[1:]]
p, n, u, l, i=C.c_void_p,C.c_size_t,C.c_uint32,C.c_uint64,C.c_int32
u_ptr=C.POINTER(u)
read=C.CFUNCTYPE(i,p,C.POINTER(l),n,p,n)
reply=C.CFUNCTYPE(i,p,l,l,i,u_ptr,n,p,n)
class Transport(C.Structure):
    _fields_=[('ctx',p),('next',read),('reply',reply)]
session.blood_reader_session_loop.argtypes=[C.POINTER(Transport)]
session.blood_reader_session_loop.restype=i
original.blood_render_html_scaled.argtypes=[p,n,u,u,u,u,u,p,n,u_ptr,n]
original.blood_render_html_scaled.restype=i

documents=[Path('out/page-%d.html'%a).read_bytes() for a in range(3)]
documents += [Path('out/live-fixture.html').read_bytes(),b"""<!doctype html>
<style>body{height:2300px;background:#123456}h1{position:fixed;top:0;color:white}
p{position:sticky;top:45px}</style><h1>Fixed</h1><p>Sticky</p>"""]
geometries=[(360,600,4),(393,601,11),(360,600,12)]
scrolls=[0,1,16,40,240,451,800,16384,348,200,0]
commands=[]
gen=0
for doc,content in enumerate(documents):
    for w,h,q in geometries:
        gen+=1
        commands.append([1,gen,w,h,q,0,content,doc])
        commands.extend([2,gen,w,h,q,y,None,doc] for y in scrolls)
commands.append([5,gen,0,0,0,0,None,0])

def stats(numbers):
    return '/'.join('%.2f'%sorted(numbers)[ceil(len(numbers)*quantile)-1] for quantile in (.50,.95,.99))
errors=[]
after=[]
before=[]
opens=[]
count=0
buf=C.create_string_buffer(12000000)
@read
def take(ctx,header,fields,html,cap):
    global begin
    try:
        op,g,w,h,q,y,content,doc=commands[count]
        values=[1,op,g,count+1,w if content else 0,h if content else 0,q if content else 0,y,len(content or b'')]
        assert fields==9 and cap==65536 and values[8]<=cap
        for a,v in enumerate(values): header[a]=v
        if content:C.memmove(html,content,len(content))
        begin=perf_counter_ns()
        return 1
    except BaseException as e:
        errors.append(repr(e))
        return -1
@reply
def complete(ctx,g,seq,status,meta,fields,pixels,size):
    global count
    try:
        op,expected,w,h,q,y,_,doc=commands[count]
        assert g==expected and seq==count+1 and size<=len(buf)
        count+=1
        if op!=2:
            assert size==fields==status==0
            if op==1:opens.append((perf_counter_ns()-begin)/1e6)
            return 0
        assert size==status==4*((w*q+3)//4)*((h*q+3)//4) and fields==4
        C.memmove(buf,pixels,size)
        after.append((perf_counter_ns()-begin)/1e6)
        digest=sha256(memoryview(buf)[:size]).digest()
        m=(u*4)()
        data=documents[doc]
        assert original.blood_thread_enter()==0
        t=perf_counter_ns()
        rc=original.blood_render_html_scaled(data,len(data),w,h,h,y,q,buf,size,m,4)
        before.append((perf_counter_ns()-t)/1e6)
        assert not original.blood_last_trap_code()
        original.blood_thread_leave()
        assert rc==size and meta[:4]==list(m), (doc,w,h,q,y,rc,meta[:4],list(m))
        assert sha256(memoryview(buf)[:size]).digest()==digest, (doc,w,h,q,y,"pixel mismatch")
        return 0
    except BaseException as e:
        errors.append(repr(e))
        return -1

assert session.blood_thread_enter()==0
rc=session.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap=session.blood_last_trap_code()
session.blood_thread_leave()
assert not errors and rc==0 and trap==0 and count==len(commands),(errors,rc,trap,count)
print('PASS host Blood native parity: %d opens, %d identical metadata and full RGBA outputs, STOP'%(len(opens),len(after)))
print('Host-only wall ms p50/p95/p99. Mixed fixture sizes, no Android frames.')
print('OPEN',stats(opens),'PAINT + memcpy',stats(after),'A1 stateless',stats(before))
for index,(w,h,q) in enumerate(geometries):
    times=[k for k in range(len(after)) if (k//len(scrolls))%len(geometries)==index]
    print('%dx%d @ %.2f count=%d PAINT + memcpy %s A1 stateless %s'%(w,h,q/4,len(times),stats([after[j] for j in times]),stats([before[j] for j in times])))
