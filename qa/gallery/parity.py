"""Compare baseline and candidate across complete viewport buffers including offscreen insertion."""
import ctypes as C, sys, hashlib, base64
from struct import pack
if not __debug__:raise RuntimeError('Assertions required')
p,n,i,j,l=C.c_void_p,C.c_size_t,C.c_int32,C.c_uint32,C.c_uint64
read=C.CFUNCTYPE(i,p,C.POINTER(l),n,p,n)
reply=C.CFUNCTYPE(i,p,l,l,i,C.POINTER(j),n,p,n)
class Transport(C.Structure):_fields_=[("context",p),("read",read),("reply",reply)]
lib=C.CDLL(sys.argv[1])
operation=int(sys.argv[2])
assert operation in (13,15)
lib.blood_reader_session_loop.argtypes=[C.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
header='<style>body{margin:0;height:1200px;background:white}img{display:block}</style>'
sources=['https://other.example.org/other.png','/second.png','next.png','/last.png']
raw=''.join(sources).encode()
doc=('<!doctype html>'+header+'<div style="height:32px">Pune · पुणे</div>'+
     ''.join('<img width="64" height="64" src="'+src+'">' for src in sources)+
     '<p>Tail marker</p>').encode()
png=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAEklEQVR4nGMQq076j4wZSBcAAA2wHyFhBdbXAAAAAElFTkSuQmCC')
queue=[]
def cmd(op,rc=0,w=0,h=0,t=0,y=0,data=b''):
    seq=2**33+len(queue)+1
    queue.append(([1,op,gen,seq,w,h,t,y,len(data)],data,rc))
    return seq
def paint(y,filled):
    cmd(2,(scale,slot,filled),y=y)
gen=0
for scale in [4,11,12]:
    for slot in [2,3,4]:
        gen+=1
        cmd(1,w=393,h=160,t=scale,data=doc)
        for y in [0,64,128,228,320]:paint(y,False)
        t=cmd(operation,len(raw))
        cmd(14,-1,w=slot,t=t,data=b'BAD')
        cmd(14,-2,w=slot,t=t,data=png)
        t=cmd(operation,len(raw))
        cmd(14,w=slot,t=t,data=png)
        for y in [320,228,128,64,0,64,128]:paint(y,True)
        cmd(3)
cmd(5)
steps=0
digest=hashlib.sha256()
errors=[]
paints=0
@read
def fetch(ctx,h,fields,buf,capacity):
    try:
        attrs,body,_=queue[steps]
        assert fields==9 and len(body)<=capacity
        for k,value in enumerate(attrs):h[k]=value
        if body:C.memmove(buf,body,len(body))
        return 1
    except BaseException as e:
        errors.append(repr(e))
        return -1
@reply
def accept(ctx,g,s,rc,meta,words,buf,length):
    global steps,paints
    try:
        attrs,body,expected=queue[steps]
        assert [g,s]==attrs[2:4]
        digest.update(pack('<QQiQ',g,s,rc,words))
        if words:
            assert words==4
            digest.update(pack('<4I',*meta[:4]))
        if length:
            assert length==rc
            data=C.string_at(buf,length)
            digest.update(data)
        if attrs[1]==2:
            q,choice,filled=expected
            y=attrs[7]
            w,h=(393*q+3)//4,160*q//4
            assert meta[:4]==[1200,y,w,h] and length==w*h*4
            for image in range(1,5):
                cy=64*image-y
                if 0<=cy<160:
                    off=4*(cy*q//4*w+32*q//4)
                    assert (data[off:off+4]==bytes([22,123,98,255]))==(filled and image==choice)
            paints+=1
        elif attrs[1]==operation:
            assert rc==expected and meta[:4]==[len(x) for x in sources] and data==raw
        else:assert expected==rc and words==length==0
    except BaseException as e:errors.append((steps,repr(e)))
    steps+=1
    return 0
assert lib.blood_thread_enter()==0
rc=lib.blood_reader_session_loop(C.byref(Transport(None,fetch,accept)))
trap=lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc==trap==0 and steps==len(queue) and not errors,(rc,trap,steps,errors[:5])
print("PASS",steps,"commands",paints,"complete frames",digest.hexdigest())
