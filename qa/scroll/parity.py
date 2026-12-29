"""Compare stitched rows directly to every full 094 op 2 response."""
from pathlib import Path
from hashlib import sha256
import ctypes as c,sys
if not __debug__:raise ValueError('enable asserts')
doc=Path('article.html').read_bytes()
ys=list(map(int,Path('direct.trace').read_text().split()))
lib=c.CDLL(sys.argv[1])
p,n,i,j,l=c.c_void_p,c.c_size_t,c.c_int32,c.c_uint32,c.c_uint64
read=c.CFUNCTYPE(i,p,c.POINTER(l),n,p,n)
reply=c.CFUNCTYPE(i,p,l,l,i,c.POINTER(j),n,p,n)
class Transport(c.Structure):_fields_=[('ctx',p),('take',read),('reply',reply)]
lib.blood_reader_session_loop.argtypes=[c.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
W,H=393,601
def trial(q,seeds):
    global count
    count=0
    scales=[(1,0),(2,0)]+[(2,s) for s in seeds if s]+[(2,y) for y in ys]+[(5,0)]
    tiles={};errors=[];mismatches=[]
    digest=sha256()
    @read
    def take(ctx,h,fields,out,cap):
        op,y=scales[count]
        h[0]=1;h[1]=op;h[2]=1;h[3]=count+1
        if op==1:
            h[4]=W;h[5]=H;h[6]=q;h[8]=len(doc)
            c.memmove(out,doc,len(doc))
        elif op==2:h[7]=y
        return 1
    @reply
    def receive(ctx,g,seq,status,m,k,pixels,size):
        global count
        op,y=scales[count]
        try:
            assert seq==count+1 and g==1
            if op==2:
                stride=((W*q+3)//4)*4
                assert status==size==stride*((H*q+3)//4) and m[1]==y
                data=c.string_at(pixels,size)
                if count<=len(seeds):
                    tiles[y]=data
                else:
                    row=y
                    assembled=[]
                    while row<y+H:
                        start=min(a for a in tiles if a<=row<a+H)
                        end=min(y+H,start+H)
                        assembled.append(tiles[start][stride*(((row-start)*q+3)//4):stride*(((end-start)*q+3)//4)])
                        row=end
                    frame=b''.join(assembled)
                    digest.update(data)
                    if data!=frame:
                        mismatch=next((i for i in range(0,min(len(data),len(frame)),stride) if data[i:i+stride]!=frame[i:i+stride]),min(len(data),len(frame)))
                        mismatches.append((y,mismatch//stride,len(frame)))
            else:assert status==k==size==0
        except Exception as e:errors.append((count,repr(e)))
        count+=1
        return 0
    assert lib.blood_thread_enter()==0
    rc=lib.blood_reader_session_loop(c.byref(Transport(None,take,receive)))
    trap=lib.blood_last_trap_code()
    lib.blood_thread_leave()
    print('DPR',q/4,'frames',len(ys),'mismatches',len(mismatches),mismatches[:3],'errors',errors[:3],digest.hexdigest())
    assert rc==trap==0 and not errors and count==len(scales)
    return len(mismatches)
assert trial(8,[0,450,900])==0
assert trial(8,[0,12,462,912])==0
assert trial(12,[0,450,900])==0
assert trial(11,[0,450,900])>0
