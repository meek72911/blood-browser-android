"""Actual Blood host fractional DPR phase-aligned tile composition versus exact repaint."""
from ctypes import *
from pathlib import Path
import sys,math
lib=CDLL(sys.argv[1]);f=lib.blood_render_html_scaled
f.argtypes=[c_void_p,c_size_t,c_uint32,c_uint32,c_uint32,c_uint32,c_uint32,c_void_p,c_size_t,c_void_p,c_size_t];f.restype=c_int32
def render(data,w,h,q,y):
 pw=(w*q+3)//4;ph=(h*q+3)//4;out=create_string_buffer(pw*ph*4);meta=(c_uint32*4)()
 assert lib.blood_thread_enter()==0;rc=f(data,len(data),w,h,h,y,q,out,len(out),meta,4);trap=lib.blood_last_trap_code();lib.blood_thread_leave()
 assert rc==pw*ph*4 and trap==0,(rc,trap,list(meta))
 return out.raw,list(meta)
checks=0;fractional_pass=0;fractional_fail=0
for i in range(3):
 data=Path(f'out/page-{i}.html').read_bytes()
 for w,h in [(360,600),(393,600),(420,776),(393,601),(420,779)]:
  for q in (4,5,6,7,8,9,10,11,12,13,14,15,16):
   step=4//math.gcd(q,4)
   if h%step or ((w*q+3)//4)*((h*q+3)//4)>3000000:continue
   a,m=render(data,w,h,q,0);maxy=m[0]-h
   if maxy<step*2:continue
   start=min((3*h//4)//step*step,maxy//step*step)
   if start<step or start+2*step>h:continue
   b,n=render(data,w,h,q,start);assert n[1]==start
   # Compose at aligned origin between top and next tile, switching at aligned tile start.
   y=(start//2)//step*step;c,j=render(data,w,h,q,y)
   row=m[2]*4;off=start*q//4;seam=(start+step)*q//4;py=y*q//4;ph=m[3]
   composed=a[py*row:seam*row]+b[(seam-off)*row:(ph-(off-py))*row]
   assert len(composed)==len(c)
   if composed==c:
    if q%4:fractional_pass+=1
   elif q%4:
    fractional_fail+=1;diffs=sum(x!=z for x,z in zip(composed,c));print(f'fractional mismatch page={i} CSS={w}x{h} q={q} start={start} preview={y} bytes={diffs}; production DISABLED')
   else:raise AssertionError((i,w,h,q,start,y))
   checks+=1
   # Exact unaligned bottom is a separate viewport, never joined into the cache.
   bottom,z=render(data,w,h,q,maxy);assert z[1]==maxy and len(bottom)==len(a)
   checks+=1
print(f'{checks} actual host tile/bottom checks; integer parity passed; fractional parity {fractional_pass} exact / {fractional_fail} mismatched (fractional stitching DISABLED)')
