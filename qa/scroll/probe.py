"""Compare PAINT replies in their native physical row grid. No image resampling."""
import ctypes as c, sys, math, hashlib, itertools
from pathlib import Path
if not __debug__:raise RuntimeError("enable assertions")
casefile=Path(sys.argv[2])
libpath=Path(sys.argv[1])
assert hashlib.sha256(libpath.read_bytes()).hexdigest()=="a22fc487a68e65d7ff5ff763d57ab7402f31acc0bf9588f629847267dd4290bf"
lib=c.CDLL(str(libpath.absolute()))
p,n,i,j,l=c.c_void_p,c.c_size_t,c.c_int32,c.c_uint32,c.c_uint64
read=c.CFUNCTYPE(i,p,c.POINTER(l),n,p,n)
reply=c.CFUNCTYPE(i,p,l,l,i,c.POINTER(j),n,p,n)
class Transport(c.Structure):_fields_=[('ctx',p),('take',read),('reply',reply)]
lib.blood_reader_session_loop.argtypes=[c.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
def render(doc,w,h,q,ys,cb):
    seq=[(1,0)]+[(2,y) for y in ys]+[(5,0)]
    index=0
    errors=[]
    @read
    def take(ctx,b,fields,out,cap):
        if index>=len(seq):return 0
        op,y=seq[index]
        c.memset(b,0,9*8)
        b[0]=1;b[1]=op;b[2]=1;b[3]=index+1
        if op==1:
            b[4]=w;b[5]=h;b[6]=q;b[8]=len(doc)
            if len(doc)>cap:return 0
            c.memmove(out,doc,len(doc))
        elif op==2:b[7]=y
        return 1
    @reply
    def receive(ctx,g,num,status,m,k,pixels,size):
        nonlocal index
        op,y=seq[index]
        try:
            assert num==index+1 and g==1
            if op==2:
                stride=((w*q+3)//4)*4
                assert status==size==stride*((h*q+3)//4) and m[1]==y,(status,size,m[1],y)
                if not errors:cb(y,stride,c.string_at(pixels,size),m[0])
            else:assert status==k==size==0
        except Exception as e:errors.append((index,repr(e)))
        index+=1
        return 0
    assert lib.blood_thread_enter()==0
    rc=lib.blood_reader_session_loop(c.byref(Transport(None,take,receive)))
    trap=lib.blood_last_trap_code()
    lib.blood_thread_leave()
    assert rc==trap==0 and not errors and index==len(seq),(rc,trap,errors[:2],index)
def trial(doc,w,h,base,q,dy_set,offset=None):
    step=4//math.gcd(q,4)
    stride=offset if offset else (h*3//4)//step*step
    origins=[base,base+stride]
    total=(h*q+3)//4
    keys=[base+d for d in dy_set if 0<d<stride]
    frames={}
    bad={'exact':[],'first':[],'second':[],'length':[],'resized':[]}
    digest=hashlib.sha256()
    def check(y,pitch,direct,page):
        if y in origins:
            frames[y]=direct
            return
        top,bottom=map(frames.get,origins)
        # End the first strip at the second tile's origin. Use a physical-pixel split.
        a=(y-base)*q
        b=(base+stride-y)*q
        cut=(b+3)//4
        assert 0<cut<total
        off=(a+3)//4
        first=top[pitch*off:pitch*(off+cut)]
        second=bottom[:pitch*(total-cut)]
        digest.update(direct)
        if first!=direct[:pitch*cut]:bad['first'].append(y)
        if second!=direct[pitch*cut:]:bad['second'].append(y)
        if first+second!=direct:bad['exact'].append(y)
        # Compare 096 forced CSS-end split separately from actual raster parity.
        # The existing 096 eligibility gate intentionally excludes q=11.
        before=total-off
        after=((y+h-base-stride)*q+3)//4-((h-stride)*q+3)//4
        if before+after!=total:bad['length'].append(y)
        boundary=((h-(y-base))*total*2+h)//(2*h)
        resized=before!=boundary or after!=total-boundary
        if resized:bad['resized'].append(y)
        with casefile.open("a") as out:
            print(w,h,base,y,base+stride,off,cut,int(first+second==direct),int(resized),page,file=out)
    render(doc,w,h,q,origins+keys,check)
    print(f'{w}x{h} q{q} start={base} delta={stride} n={len(keys)}',*(f'{k}={len(v)}' for k,v in bad.items()),'first-fails',bad['exact'][:3],'digest',digest.hexdigest()[:16])
    return len(keys),len(bad['exact'])
article=Path("article.html").read_bytes()
rich=("<!doctype html><body><main>"+("<h2>Quiet river</h2><p>Pune · पुणे. <b>At noon</b> the <i>river</i> runs <u>below the path</u>. <s>West</s> east.</p><hr>"*32)+"</main></body>").encode()
if __name__=="__main__":
    print("negative controls, forced off-phase sources")
    trial(article,393,601,0,11,range(12,449,12),450)
    trial(article,245,363,0,11,[i for i in range(1,130) if i%4])
    print("matched origins, q=11")
    for doc in [article,rich]:
        print(hashlib.sha256(doc).hexdigest())
        for w,h in [(393,601),(245,363),(196,240),(292,440)]:
            for base in [0,1,2,3]:
                trial(doc,w,h,base,11,range(4,3*h//4,max(4,(h//80)*4)))
