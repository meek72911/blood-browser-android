"""Offline native test and callback timing harness. No network or Android dependencies."""
import ctypes as C, math, csv, sys, hashlib
from struct import pack
from zlib import crc32,compress
from time import monotonic_ns, thread_time_ns
if not __debug__: raise RuntimeError('Enable assertions')
p,n,u,l,i=C.c_void_p,C.c_size_t,C.c_uint32,C.c_uint64,C.c_int32
read=C.CFUNCTYPE(i,p,C.POINTER(l),n,p,n)
reply=C.CFUNCTYPE(i,p,l,l,i,C.POINTER(u),n,p,n)
class Transport(C.Structure): _fields_=[('ctx',p), ('next',read), ('reply',reply)]
lib=C.CDLL(sys.argv[1])
lib.blood_reader_session_loop.argtypes=[C.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
profile=len(sys.argv)>2
base=2**33
colors=[(180,19,51,255),(11,93,92,255),(87,70,211,255),(187,48,43,255)]
refs=('/first.png','b.png','/third.png','d.png')
def chunk(tag,b):return pack('>I',len(b))+tag+b+pack('>I',crc32(tag+b))
def png(j=0,w=32,h=32,level=-1):
    raw=(b'\0'+bytes(colors[j])*w)*h
    return b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',pack('>IIBBBBB',w,h,8,6,0,0,0))+chunk(b'IDAT',compress(raw,level))+chunk(b'IEND',b'')
def image(src):return '<img width="64" height="64" src="'+src+'">'
prefix='<!doctype html><style>body{margin:0;background:white;height:2600px}button{height:48px;width:110px}img{display:block}</style><div style="height:64px"><button type="button" id="update">Update</button></div>'
page=''.join(map(image,refs))+image('/fifth.png')
body=''.join('<p>Section %d. A synthetic text paragraph.</p>'%j for j in range(30))
items=[]
g=0
iteration=0
def cmd(op,expect=0,x=0,y=0,t=0,scroll=0,payload=b'',gen=None,label=''):
    seq=base+len(items)+1
    items.append(([1,op,g if gen is None else gen,seq,x,y,t,scroll,len(payload)],payload,expect,label,iteration))
    return seq
def start(q=4,html=page):
    global g
    g+=1
    cmd(1,x=393,y=(601 if profile else 224),t=q,payload=(prefix+html+body).encode(),label='open')
def paint(q,filled=(),scroll=0,label=''):
    return cmd(2,(q,tuple(filled)),scroll=scroll,label=label)
def choose(seq,slot=0,data=b'',expect=0,**kw):return cmd(14,expect,x=slot,t=seq,payload=data,**kw)
def list_more(slots=refs):return cmd(15,slots)
def correctness():
    cmd(15,-2)
    for q in (4,11,12):
        start(q)
        offsets=[0,64,136,252]
        for y in offsets: paint(q,scroll=y)
        prev=paint(q)
        cmd(12,b'update',x=40,y=24,t=prev)
        loaded=[]
        for j in [2,0,3,1]:
            remain=tuple(r for k,r in enumerate(refs) if k not in loaded)
            t=list_more(remain)
            choose(t)
            choose(t,1,png(),-2)
            old=list_more(remain)
            t=list_more(remain)
            choose(old,1,png(),-2)
            choose(t,1,png(),-2,gen=g+1)
            choose(t,len(remain)+1,png(),-1)
            cmd(12,b'update',x=40,y=24,t=prev)
            choose(t,remain.index(refs[j])+1,png(j))
            choose(t,1,png(),-2)
            cmd(12,x=40,y=24,t=prev)
            loaded.append(j)
            for y in offsets:paint(q,loaded,y)
            prev=paint(q,loaded)
            cmd(12,b'update',x=40,y=24,t=prev)
            cmd(9)
            cmd(13)
            cmd(10,-1,payload=png())
        cmd(15)
        cmd(3)
    start()
    for key in ('x','y','t','scroll'):cmd(15,-1,**{key:1})
    cmd(15,-1,payload=b'x')
    t=list_more()
    start()
    choose(t,1,png(),-2)
    cmd(9,refs[0].encode())
    cmd(10,payload=png())
    cmd(15)
    start()
    t=cmd(13,refs)
    choose(t,1,png())
    cmd(15)
    # Two exact 6144-byte images reach the aggregate encoded budget.
    exact=png(0,12,124,0)
    assert len(exact)==6144
    start()
    paint(4)
    choose(list_more(),1,exact)
    choose(list_more(refs[1:]),1,png(1,12,125,0),-1)
    paint(4,[0])
    choose(list_more(refs[1:]),1,png(1,12,124,0))
    cmd(15)
    paint(4,[0,1])
    # Same test with total pixel budget on highly compressible sources.
    start()
    paint(4)
    choose(list_more(),1,png(0,128,64))
    choose(list_more(refs[1:]),1,png(1,128,65),-1)
    paint(4,[0])
    t=list_more(refs[1:])
    choose(t,1,b'broken',-1)
    choose(t,1,png(1),-2)
    choose(list_more(refs[1:]),1,png(1,128,64))
    cmd(15)
    paint(4,[0,1])
    start(html=image('x'*2048)+page)
    choose(list_more(('x'*2048,)),1,png())
    cmd(15)
    for tail in ('<meta http-equiv="content-security-policy">','<base href="/">','<picture></picture>',
                 '<img src="data:image/png;base64,AAAA">','<img srcset="a 2x">','<img src="a" src="b">'):
        start(html=page+tail)
        cmd(15)
    for css in ('visibility:hidden','display:none','opacity:0','pointer-events:none'):
        start(html='<div style="'+css+'">'+image('/skip')+'</div>'+page)
        choose(list_more())
if profile:
    operation=int(sys.argv[2])
    assert operation in (13,15)
    for iteration in range(-10,100):
        start(11)
        paint(11,label='initial')
        paint(11,label='warm')
        t=cmd(operation,refs,label='list')
        choose(t,3,png(2),label='insert')
        paint(11,[2],label='repaint')
        paint(11,[2],label='retained')
else:correctness()
cmd(5)
errors=[]
pos=0
painted=0
blank={}
samples=[]
@read
def take(ctx,header,nfields,src,capacity):
    global wall,cpu
    try:
        fields,data,_,_,_=items[pos]
        assert nfields==9 and len(data)<=capacity
        for j,k in enumerate(fields):header[j]=k
        if data:C.memmove(src,data,len(data))
        cpu=thread_time_ns()
        wall=monotonic_ns()
        return 1
    except BaseException as e:
        errors.append(repr(e));return -1
@reply
def done(ctx,gen,seq,status,meta,nfields,data,size):
    global pos,painted
    elapsed=monotonic_ns()-wall
    run=thread_time_ns()-cpu
    fields,_,expect,label,index=items[pos]
    if profile and index>=0 and label:samples.append((index,label,elapsed,run))
    try:
        assert [gen,seq]==fields[2:4]
        if fields[1]==2:
            q,filled=expect
            y=fields[7]
            w,h=(393*q+3)//4,((601 if profile else 224)*q+3)//4
            assert nfields==4 and meta[:4]==[2600,y,w,h],meta[:4]
            assert status==size==4*w*h
            if not profile:
                frame=C.string_at(data,size)
                if not filled:
                    assert blank.setdefault((gen,y),frame)==frame
                else:
                    wanted=bytearray(blank[gen,y])
                    for j in filled:
                        row=bytes(colors[j])*(64*q//4)
                        top=(64*(j+1)-y)*q//4
                        for r in range(max(top,0),min(h,top+64*q//4)):
                            wanted[r*w*4:r*w*4+len(row)]=row
                    assert wanted==frame,next(j for j,(a,b) in enumerate(zip(wanted,frame)) if a!=b)
            else:
                center=C.string_at(data+(224*q//4*w+32*q//4)*4,4)
                assert (center==bytes(colors[2]))==bool(filled)
            painted+=1
        elif isinstance(expect,(bytes,tuple)):
            raw=expect if isinstance(expect,bytes) else ''.join(expect).encode()
            lengths=[] if isinstance(expect,bytes) else [len(e) for e in expect]
            assert nfields==4 and meta[:4]==lengths+[0]*(4-len(lengths))
            assert status==size==len(raw) and C.string_at(data,size)==raw
        else:assert status==expect and not size and not nfields,(status,expect)
    except BaseException as e:errors.append((pos,fields[1],gen,seq,status,repr(e)))
    pos+=1
    return 0
assert lib.blood_thread_enter()==0
rc=lib.blood_reader_session_loop(C.byref(Transport(None,take,done)))
trap=lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc==trap==0 and pos==len(items) and not errors,(rc,trap,pos,len(errors),errors[:10])
print('PASS Linux host',pos,'replies',painted,'paints',hashlib.sha256(open(sys.argv[1],'rb').read()).hexdigest())
if profile:
    with open(sys.argv[3],'w') as f:
        out=csv.writer(f)
        out.writerow(('index','phase','wall_ns','thread_cpu_ns'))
        out.writerows(samples)
    print('100 post-warmup samples each. Callback entry milliseconds wall p50/p95/p99, thread CPU p50/p95/p99')
    for phase in ('open','initial','warm','list','insert','repaint','retained'):
        result=[]
        for k in (2,3):
            ns=sorted(s[k] for s in samples if s[1]==phase)
            assert len(ns)==100
            result.extend('%.4f'%(ns[j-1]/1e6) for j in (50,95,99))
        print(phase,*result)
