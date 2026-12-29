"""Linux host session only, pure synthetic pages, no actions."""
from ctypes import *
from hashlib import sha256
from pathlib import Path
import sys
if not __debug__:
    raise RuntimeError('Assertions required')
lib=CDLL(sys.argv[1])
baseline=sys.argv[2:]==['--baseline']
assert len(sys.argv)==2 or baseline
take_t=CFUNCTYPE(c_int,c_void_p,POINTER(c_uint64),c_size_t,c_void_p,c_size_t)
reply_t=CFUNCTYPE(c_int,c_void_p,c_uint64,c_uint64,c_int,POINTER(c_uint32),c_size_t,c_void_p,c_size_t)
class Transport(Structure):
    _fields_=[('ctx',c_void_p),('take',take_t),('reply',reply_t)]

commands=[]; gen=0
cases={}
def issue(op,x=0,y=0,frame=0,data=b'',expected=None):
    seq=len(commands)+1
    commands.append(([1,op,gen,seq,x,y,frame,0,len(data)],data,expected))
    return seq

def page(tag,want,rule='',inner='',wrap='',after='',extra='',pixel=False,text='Update'):
    global gen
    gen+=1
    element=('<a href="/owned" class="t">Update</a>' if op==6 else
             '<button type="button" id="update" class="t">Update</button>')
    element=element.replace("Update",text)
    if wrap:
        element='<div style="'+wrap+'">'+element+'</div>'
    markup='<!DOCTYPE html><style>body{margin:8px;font:20px/30px sans-serif}button{width:110px;height:46px;background:#eee;color:black;font:inherit}.t{'+rule+'}.o{position:absolute;left:8px;top:8px;width:110px;height:46px;'+inner+'}'+extra+'</style><body>'+element+after+'</body>'
    cases[gen]=(q,op,tag,want,pixel)
    issue(1,180,110,q,markup.encode())
    seq=issue(2)
    issue(op,28,24,seq if op==12 else 0,expected=want)
    issue(2)

for q in (4,11,12):
 for op in (6,12):
    cover='<div class="o"></div>'
    page('base',True)
    for name,style in [('pointer','pointer-events:none'), ('hidden','visibility:hidden'),('collapse','visibility:collapse'),
                       ('display','display:none'),('opacity','opacity:0')]:
        page('target-'+name,False,rule=style)
        page('ancestor-'+name,False,wrap=style)
    page('ancestor-override',False,wrap='pointer-events:none',rule='pointer-events:auto')
    page('visibility-override',False,wrap='visibility:hidden',rule='visibility:visible')
    page('direct-reset',True,rule='pointer-events:none;pointer-events:auto;visibility:hidden;visibility:visible')
    if op==6:
        page('hidden-child',False,text='<span style="visibility:hidden">Update</span>')
        page('disabled-child',False,text='<span style="pointer-events:none">Update</span>')
    for name,style in [('pe-empty','pointer-events:none'),('pe-clear','pointer-events:none;background:transparent'),
                       ('hidden-red','visibility:hidden;background:red'), ('hidden','visibility:hidden'),
                       ('opacity-pe','opacity:0;pointer-events:none;background:red')]:
        page(name,not baseline,inner=style,after=cover,pixel=True)
    for name,style in [('ordinary-empty',''),('ordinary-red','background:red'),('opaque-pe','pointer-events:none;background:red'),
                       ('alpha-pe','pointer-events:none;background:rgba(120,100,90,.5)'), ('opacity-only','opacity:0'),
                       ('border-pe','pointer-events:none;border:1px solid red'),('outline-pe','pointer-events:none;outline:1px solid red'),
                       ('shadow-pe','pointer-events:none;box-shadow:0 0 10px red'),('image-pe','pointer-events:none;background:linear-gradient(red,blue)'),
                       ('fixed','position:fixed;pointer-events:none'),('transform','pointer-events:none;transform:translateX(1px)')]:
        page(name,False,inner=style,after=cover)
    page('nested-visible',False,inner='visibility:hidden',after='<div class="o"><span style="visibility:visible">Child</span></div>')
    page('nested-auto',False,inner='pointer-events:none',after='<div class="o"><div style="pointer-events:auto">Click</div></div>')
    page('text-pe',False,inner='pointer-events:none',after='<div class="o">Cover</div>')
    page('generated-pe',False,inner='pointer-events:none',after=cover,extra='.o::before{content:"Cover"}')
    page('other-button',False,inner='pointer-events:none',after='<button type="button" id="other" class="o">Other</button>')
    page('two-passive',not baseline,inner='pointer-events:none',after=cover+cover,pixel=True)
    page('pointer-disabled-underlay',False,rule='pointer-events:none',inner='visibility:hidden',after=cover)
    page('hidden-underlay',False,rule='visibility:hidden',inner='pointer-events:none',after=cover)
    page('passive-border-image',False,inner='pointer-events:none;border-image:linear-gradient(red,blue) 2',after=cover)
    page('transparent-styled',False,inner='pointer-events:none;filter:blur(1px)',after=cover)
    page('top-hidden-child',False,inner='visibility:hidden',after='<div class="o"><div style="visibility:visible;width:64px;height:40px;background:red"></div></div>')
    page('passive-inner',False,inner='pointer-events:none',after='<div>'+cover+'</div>')
    page('two-covers',False,inner='pointer-events:none',after=cover+'<div class="o" style="pointer-events:auto"></div>')
    page('unsupported-inline',False,inner='pointer-events:none',after='<span class="o"></span>')
issue(5)
errors=[];idx=0;images={};ref={};hits={6:0,12:0}
@take_t
def take(ctx,h,n,buf,cap):
    try:
        head,data,expected=commands[idx]
        assert n==9 and len(data)<=cap
        for j,v in enumerate(head):h[j]=v
        if data:memmove(buf,data,len(data))
        return 1
    except BaseException as ex:
        errors.append(repr(ex))
        return -1
@reply_t
def reply(ctx,g,s,rc,m,n,p,z):
    global idx
    try:
        h,data,expected=commands[idx]
        op=h[1]
        assert (g,s)==tuple(h[2:4])
        if op==2:
            q,kind,tag,want,pixel=cases[g]
            assert n==4 and m[1]==0 and m[2]==(180*q+3)//4 and m[3]==(110*q+3)//4 and z==rc==4*m[2]*m[3]
            digest=sha256(string_at(p,z)).hexdigest()
            assert images.setdefault(g,digest)==digest
            if tag=='base':ref[q,kind]=digest
            if pixel:assert ref[q,kind]==digest,'overlay changed pixels'
        elif expected:
            value=b'/owned' if op==6 else b'update'
            assert rc==z==len(value) and n==4 and m[:4]==[0]*4 and string_at(p,z)==value
            hits[op]+=1
        else:
            assert rc==z==n==0
    except BaseException as ex:
        errors.append((idx,cases.get(g),rc,z,repr(ex)))
    idx+=1
    return 0
assert lib.blood_thread_enter()==0
lib.blood_reader_session_loop.argtypes=[POINTER(Transport)]
rc=lib.blood_reader_session_loop(byref(Transport(None,take,reply)))
trap=lib.blood_last_trap_code()
lib.blood_thread_leave()
print('Host library',sha256(Path(sys.argv[1]).read_bytes()).hexdigest())
print('Frame sequence digest',sha256(''.join(images.values()).encode()).hexdigest())
print('Cases',len(cases),'commands',idx,'hits',hits,'errors',len(errors))
assert rc==trap==0 and idx==len(commands) and not errors,(rc,trap,errors[:15])
print('PASS','baseline' if baseline else 'candidate','DPR 1, 2.75 and 3, unchanged before and after frames')
