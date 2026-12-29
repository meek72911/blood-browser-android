from ctypes import *
from pathlib import Path
from hashlib import sha256
import sys
lib=CDLL(sys.argv[1]); f=lib.blood_render_html; f.argtypes=[c_void_p,c_size_t,c_uint32,c_uint32,c_uint32,c_void_p,c_size_t,c_void_p,c_size_t]; f.restype=c_int32
checks=0
for p in range(4):
    data=Path(f'out/page-{p}.html' if p<3 else 'out/live-fixture.html').read_bytes(); img=[]
    for y in (0,1000,16384):
        w,h=390,640
        out=create_string_buffer(w*h*4); meta=(c_uint32*2)()
        assert lib.blood_thread_enter()==0
        rc=f(data,len(data),w,h,y,out,len(out),meta,2); trap=lib.blood_last_trap_code();lib.blood_thread_leave()
        assert rc==w*h*4 and trap==0 and h<=meta[0]<=16384 and meta[1]==min(y,meta[0]-h),(p,y,rc,trap,list(meta))
        img.append(sha256(out.raw).hexdigest());checks+=1
        if y==0:
            assert len(set(out.raw))>10;checks+=1
            try:
                from PIL import Image
                Image.frombytes('RGBA',(w,h),out.raw).save(f'out/page-{p}.png')
            except ImportError:pass
    if p==1:
        assert len(set(img))==3;checks+=1
    print('native route',p,'height',meta[0],img[0][:16])
print(checks,'dynamic route raster/scroll checks PASS')
