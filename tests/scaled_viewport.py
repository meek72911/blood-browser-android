"""Actual native Blood paint-scale API. Measure host work only; no Android FPS claim."""
from ctypes import *
from pathlib import Path
from hashlib import sha256
import sys,time
lib=CDLL(sys.argv[1]);f=lib.blood_render_html_scaled
f.argtypes=[c_void_p,c_size_t,c_uint32,c_uint32,c_uint32,c_uint32,c_uint32,c_void_p,c_size_t,c_void_p,c_size_t];f.restype=c_int32
checks=0
def render(data,w,h,q,y):
    global checks
    pw=(w*q+3)//4;ph=(h*q+3)//4
    out=create_string_buffer(pw*ph*4);meta=(c_uint32*4)()
    assert lib.blood_thread_enter()==0
    start=time.perf_counter();rc=f(data,len(data),w,h,h,y,q,out,len(out),meta,4);ms=(time.perf_counter()-start)*1000
    trap=lib.blood_last_trap_code();lib.blood_thread_leave()
    assert rc==pw*ph*4 and trap==0,(w,h,q,y,rc,trap,list(meta))
    assert meta[0]>=h and meta[0]<=16384 and meta[1]==min(y,max(0,meta[0]-h)) and meta[2]==pw and meta[3]==ph
    checks+=2
    return out.raw,list(meta),ms
for i in range(4):
    data=Path(f'out/page-{i}.html' if i<3 else 'out/live-fixture.html').read_bytes()
    hashes=set();height=None
    for q in (4,7,8,11,12):
        pixels,meta,ms=render(data,360,600,q,0)
        if height is None:height=meta[0]
        assert height==meta[0],(i,q,height,meta[0]);checks+=1
        hashes.add(sha256(pixels).hexdigest());print(f'host page={i} DPR={q/4:.2f} raster={meta[2]}x{meta[3]} CSS pageH={meta[0]} work={ms:.1f}ms')
        if i==1 and q in (4,12):
            try:
                from PIL import Image
                Image.frombytes('RGBA',(meta[2],meta[3]),pixels).save(f'out/article-dpr-{q}.png')
            except ImportError:pass
    assert len(hashes)==5;checks+=1
    # Integer-scale overlapping rows must match exactly for bundled static pages. Live is never stitched.
    if i<3:
        for q in (4,8,12):
            a,m,_=render(data,360,600,q,0);b,n,_=render(data,360,600,q,300)
            off=n[1]*(q//4);row=m[2]*4;over=m[3]-off
            if over>0:assert a[off*row:]==b[:over*row],(i,q,m,n)
            checks+=1
print(f'{checks} actual scaled Blood viewport and static tile-overlap host checks PASS')
