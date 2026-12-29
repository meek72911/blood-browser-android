"""Linux retained-session proof. Byte-only fixtures and hand-authored typed writes. No script evaluator."""
import ctypes as c,sys,hashlib
from pathlib import Path
if not __debug__:raise ValueError('enable assertions')
page=(Path(__file__).resolve().parents[1]/'device/page.html').read_bytes()
assert hashlib.sha256(page).hexdigest()=="be438816ded2367568dd61442e9e6157ac1046519353386475dbce9ab32ef363"
nodes=[['update','Update',''],['panel','Ready','']]
assert nodes==[['update','Update',''],['panel','Ready','']]
def body(state):
    rows=[nodes[0],['panel',*state]]
    return ''.join('\t'.join(row)+'\n' for row in rows).encode()
ready=body(('Ready',''))
queued=body(('Queued',''))
expanded=body(('Updated · पुणे','expanded'))
p,n,i,j,l=c.c_void_p,c.c_size_t,c.c_int32,c.c_uint32,c.c_uint64
read=c.CFUNCTYPE(i,p,c.POINTER(l),n,p,n)
reply=c.CFUNCTYPE(i,p,l,l,i,c.POINTER(j),n,p,n)
class Transport(c.Structure):_fields_=[('ctx',p),('take',read),('reply',reply)]
cmds=[]
doc=(1<<34)
seq=(1<<35)
def issue(op,want=0,x=0,y=0,frame=0,scroll=0,data=b'',g=None):
    global seq
    seq+=1
    cmds.append(([1,op,doc if g is None else g,seq,x,y,frame,scroll,len(data)],data,want))
    return seq
def openpage(q=4,data=page,w=393,h=420):
    global doc
    doc+=1
    issue(1,x=w,y=h,frame=q,data=data)
def paint():return issue(2,'paint')
def click(f,want=b'update',x=40,y=40):issue(12,want,x,y,f)
def snapshot(f,want=0,x=40,y=40,**kw):issue(17,want,x,y,f,**kw)

def write(f,payload=b'panelQueued',name=5,token=0,rc=-1,**kw):
    issue(11,rc,name,token,f,data=payload,**kw)
def pair(f,state=ready,x=40,y=40):
    click(f,x=x,y=y)
    snapshot(f,state,x=x,y=y)
last='panelexpandedUpdated · पुणे'.encode()
snapshot(3,-2)
profiles=[(393,420,4),(393,601,11),(390,644,12),(360,500,10),(345,480,16),(393,120,4)]
for w,h,q in profiles:
    openpage(q,w=w,h=h)
    first=paint()
    write(first)
    click(first);write(first)
    click(first);snapshot(first,x=41);snapshot(first)
    click(first);snapshot(first,-2,g=doc+1);snapshot(first)
    click(first);snapshot(first,-1,data=b'x');snapshot(first)
    click(first);snapshot(first,-1,x=w)
    click(first);snapshot(first,-1,y=h)
    click(first);snapshot(first&0xffffffff)
    click(first);snapshot(0,-1)
    click(first,0,x=w-1);snapshot(first)
    click(first,0,x=0);snapshot(first)
    pair(first);snapshot(first);write(first)
    pair(first);write(0);write(first)
    pair(first);write(first&0xffffffff)
    pair(first);write(first,rc=-2,g=doc+1)
    pair(first);write(first,scroll=1)
    pair(first);write(first,name=4,token=1)
    pair(first);write(first,last,token=8)
    pair(first);write(first,b'panelother')
    pair(first);write(first,b'panelQueued\x00')
    pair(first);write(first,b'panelQueued\xff')
    pair(first);write(first,b'panelQueued\t')
    pair(first);write(first,b'panelQueued',token=1)
    again=paint();click(first,0);snapshot(again)
    pair(again,x=19,y=24);write(again,rc=0)
    write(again);click(again,0);snapshot(again)
    mid=paint();pair(mid,queued);write(mid)
    pair(mid,queued);write(again,last,token=8)
    pair(mid,queued);mid2=paint();write(mid2,last,token=8)
    pair(mid2,queued,x=45,y=42);write(mid2,last,token=8,rc=0)
    end=paint();pair(end,expanded);write(end,last,token=8)
    final=paint();pair(final,expanded)
    issue(3);snapshot(final,-2);write(final,rc=-2)
for edited in (page+b' ',page.replace(b'Promise',b'Removed'),page.replace(b'Ready',b'OTHER'),
               page.replace(b'Place',b'Other'),page.replace(b'panel" aria-live',b'panel" class="hidden" aria-live'),
               page.replace(b'</main>',b'<div id="panel">Extra</div></main>')):
    openpage(data=edited)
    f=paint();click(f);snapshot(f);write(f)
openpage();f=paint();pair(f)
doc+=1
issue(4);snapshot(f,-2);write(f,rc=-2)
issue(5)
def run(path,proof):
    lib=c.CDLL(str(Path(path).absolute()))
    lib.blood_reader_session_loop.argtypes=[c.POINTER(Transport)]
    lib.blood_reader_session_loop.restype=i
    index=0
    frames=[];errors=[];states=[];denied=0
    @read
    def take(ctx,h,fields,buf,cap):
        try:
            header,data,_=cmds[index]
            assert fields==9 and len(data)<=cap
            for k,v in enumerate(header):h[k]=v
            if data:c.memmove(buf,data,len(data))
            return 1
        except Exception as e:errors.append((index,repr(e)));return -1
    @reply
    def receive(ctx,g,s,status,m,k,buf,size):
        nonlocal index,denied
        h,data,want=cmds[index]
        op=h[1]
        try:
            assert (g,s)==tuple(h[2:4])
            if op==17 and not proof:want=-1
            if want=='paint':
                assert k==4 and status==size==4*m[2]*m[3] and m[1]==0
                frames.append((g,m[:4],hashlib.sha256(c.string_at(buf,size)).hexdigest()))
            elif isinstance(want,bytes):
                assert size==status==len(want) and k==4 and m[:4]==[0]*4
                value=c.string_at(buf,size)
                assert value==want
                if op==17:
                    assert size<=96
                    states.append(value)
            else:
                assert status==want and k==0 and size==0
                if op==17:denied+=1
        except Exception as e:errors.append((index,op,want,status,size,repr(e)))
        index+=1
        return 0
    assert lib.blood_thread_enter()==0
    rc=lib.blood_reader_session_loop(c.byref(Transport(None,take,receive)))
    trap=lib.blood_last_trap_code()
    lib.blood_thread_leave()
    assert rc==trap==0 and index==len(cmds) and not errors,(rc,trap,index,len(errors),errors[:12])
    print(path,index,'replies',len(frames),'frames',len(states),'allowed',denied,'no-payload responses')

    if proof:
        assert ready in states and queued in states and expanded in states
        for name,payload in [('Ready',ready),('Queued',queued),('Expanded',expanded)]:
            print(name,'count',states.count(payload),'bytes',len(payload),'hash',hashlib.sha256(payload).hexdigest())
    for ix in range(0,6*len(profiles),6):
        group=[r[2] for r in frames[ix:ix+6]]
        assert group[0]==group[1] and group[2]==group[3] and group[4]==group[5] and len(set(group))==3
    print('frame digest',hashlib.sha256(repr(frames).encode()).hexdigest())
    return frames
candidate=run(sys.argv[1],True)
if len(sys.argv)>2:
    # Original 098 accepts generic updates only. Compare the identical command stream
    # excluding refused mutations, using unframed op11 for each authorized write.
    cmds=[(h,data,want) for h,data,want in cmds if h[1]!=11 or want==0]
    for h,data,want in cmds:
        if h[1]==11:h[6]=0
    assert candidate==run(sys.argv[2],False)
    print('PASS identical raw frame hashes and metadata across candidate and original 098')
