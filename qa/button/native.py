"""Host-only synthetic PAINT and BUTTON checks. No JavaScript, navigation or network."""
from pathlib import Path
from hashlib import sha256
import ctypes as C
import sys

if not __debug__:
    raise RuntimeError('Enable assertions')
p,n,i,u,l=C.c_void_p,C.c_size_t,C.c_int32,C.c_uint32,C.c_uint64
read=C.CFUNCTYPE(i,p,C.POINTER(l),n,p,n)
reply=C.CFUNCTYPE(i,p,l,l,i,C.POINTER(u),n,p,n)

class Transport(C.Structure):
    _fields_=[('ctx',p),('next',read),('reply',reply)]

baseline=sys.argv[2:]==['--baseline']
assert len(sys.argv)==2 or baseline
lib=C.CDLL(sys.argv[1])
lib.blood_reader_session_loop.argtypes=[C.POINTER(Transport)]
lib.blood_reader_session_loop.restype=i
fixture=(Path(__file__).resolve().parent.parent/'device/page.html').read_bytes()
assert sha256(fixture).hexdigest()=='be438816ded2367568dd61442e9e6157ac1046519353386475dbce9ab32ef363'
commands=[]
gen=0
seq=2**32+555
count=0
errors=[]
pairs={}
frame=0
name=''
def cmd(op,expected=0,x=0,y=0,q=0,scroll=0,data=b'',g=None):
    global seq
    seq+=1
    commands.append((name,[1,op,gen if g is None else g,seq,x,y,q,scroll,len(data)],data,expected))
    return seq

def page(tag,doc=fixture,q=4):
    global gen,name
    gen+=1
    name=tag
    cmd(1,x=393,y=224,q=q,data=doc)
def paint(scroll=0,label='before'):
    global frame
    frame=cmd(2,('paint',gen,scroll,label),scroll=scroll)
    return frame
def button(expected=0,x=40,y=40,screen=None,**kw):
    cmd(12,-1 if baseline else expected,x=x,y=y,q=frame if screen is None else screen,**kw)

for q in (4,11,12):
    page('fixture-'+str(q),q=q)
    button(screen=seq)
    first=paint()
    button(b'update')
    button(b'update',x=19,y=24)
    button(x=0,y=0)
    button(x=90,y=100)
    button(x=392,y=223)
    button(-1,x=393)
    button(-1,y=224)
    button(-1,scroll=1234)
    button(-1,screen=0)
    button(-1,data=b'payload')
    button(-2,g=gen+1)
    button(-2,g=gen-1)
    button(screen=frame & 0xffffffff)
    cmd(6,x=40,y=40)
    paint()
    button(screen=first)
    button(b'update')
    if baseline:
        cmd(11,x=5,y=8,data=b'panelexpandedUpdated')
    else:
        cmd(17,b'update\tUpdate\t\npanel\tReady\t\n',x=40,y=40,q=frame)
        cmd(11,x=5,q=frame,data=b'panelQueued')
    button()
    stale=frame
    paint(label='after')
    button(screen=stale)
    button(b'update')
    paint(label='after')
    cmd(3)
    button(-2)
    scrolled=fixture.replace(b'<main>',b'<main><div style="height:300px"></div>').replace(b'</main>',b'<div style="height:480px"></div></main>')
    page('scroll-'+str(q),scrolled,q)
    paint()
    button()
    button(scroll=300)
    paint()
    paint(300)
    button(b'update',scroll=300)
    button(scroll=299)
    button()
    paint(300)
    paint(325)
    button(y=20,scroll=325)
    paint(325)
    paint(400)
    button(scroll=400)
    paint(400)
    gen+=1
    cmd(4)
    button(-2,g=gen-1)

base='<button type="button" id="update">Update</button>'
def html(body,style=''):
    return ('<!doctype html><style>body{margin:16px}button{height:48px;width:110px}'+style+'</style><body>'+body+'</body>').encode()

def check(tag,doc,expected=0):
    page(tag,doc)
    paint()
    button(expected)
    paint()

check('plain',html(base),b'update')
check('class',html(base.replace('id=', 'class="field" id=')),b'update')
check('case',html(base.replace('"button"', '"BUTTON"')),b'update')
check('id64',html(base.replace('update','_'+'a'*63)),b'_'+b'a'*63)
check('two',html(base+base.replace('update','second')),b'update')
check('reflow',html(base+'<div id="panel">Ready</div>'),b'update')
page('mutation shifts second button',html('<div id="panel">Before</div>'+base, '#panel{height:24px}#panel.expanded{height:112px}'))
prior=paint()
button(b"update",y=60)
paint()
prior=frame
cmd(11,x=5,y=8,data=b'panelexpandedAfter')
button(y=60)
button(y=144)
paint(label='moved')
button(screen=prior,y=144)
button(y=60)
button(b'update',y=144)
paint(label='moved')
for key in ('','0bad','-bad','a b','a:b','a/b','π','a'*65,'#update'):
    check('bad-id-'+key,html(base.replace('update',key)))
for attr in ('disabled','aria-disabled="true"','onclick="ignored"','aria-hidden="true"','contenteditable','hidden','inert','form="f"','popovertarget="k"','type="submit"','ID="other"'):
    check('attr-'+attr,html(base.replace('>Update',' '+attr+'>Update')))
for rule in ('opacity:0','visibility:hidden','display:none','overflow:hidden','pointer-events:none','color:transparent','clip-path:circle(1px)','border-radius:27px','transform:translateX(1px)','position:relative','margin-left:-40px'):
    check('css-'+rule,html(base,'button{'+rule+'}'))
for wrapper in ('fieldset disabled','form','a href="/else"','div hidden','div inert','div style="opacity:.5"','label','div style="overflow:hidden"'):
    check(wrapper,html('<'+wrapper+'>'+base+'</'+wrapper.split()[0]+'>'))
for tag,body in [
    ('duplicate',base+base), ('duplicate-hidden',base+'<div hidden id="update">Other</div>'),
    ('nested',base.replace('Update','<span>Update</span>')), ('empty',base.replace('Update','')),
    ('spaces',base.replace('Update','   ')), ('default',base.replace('type="button"','')),
    ('submit',base.replace('"button"','"submit"')), ('reset',base.replace('"button"','"reset"')),
    ('absolute',base+'<div style="position:absolute;top:16px;left:16px;width:100px;height:44px"></div>'),
    ('fixed',base+'<div style="position:fixed;top:16px;left:16px;width:100px;height:44px"></div>'),
    ('overlap',base+'<div style="margin-top:-40px;height:44px;background:red"></div>'),
    ('overlap-edge',base+'<div style="margin-top:-10px;height:44px;background:red"></div>'),
    ('transform',base+'<div style="transform:translateY(-50px)">Cover</div>'),
    ('two-overlap',base+base.replace('id="update"','id="second" style="margin-left:-96px"')),
    ('pseudo',base+'<style>button::before{content:"X"}</style>'),
    ('button-budget',base+'<div></div>'*550)
]:
    check(tag,html(body))
check("outline-overlap",html(base+'<div style="height:40px;outline:60px solid black"></div>'))
check("ancestor-outline",html('<div style="outline:12px solid black;outline-offset:-20px">'+base+'</div>'))
check("invisible",html(base,'button{color:white;background:white;border:none}'))
check("transparent",html(base,'button{background:transparent}'))
check("gradient",html(base,'button{background:white linear-gradient(red,blue)}'))
check("display-contents",html('<div style="display:contents">'+base+'</div>'))
check("fragment-overflow",html('<div style="height:8px">Before</div>'+base))
for blank in ('&nbsp;','&#x2009;',' &#160; ','&#x200b;','&#x2063;','&#x2800;','&#10;&nbsp;&#10;'):
    check('empty label '+blank,html(base.replace('Update',blank),'button{white-space:pre}'))
check('tiny',html(base.replace('Update','i'),'button{font-size:1px}'))
check('cropped',html(base,'button{text-indent:106px}'))
check('marathi',html(base.replace('Update','पुणे')),b'update')
page('link',html('<a href="/link">Link text</a>'))
paint()
button(x=28,y=24)
cmd(6,b'/link',x=28,y=24)
paint()
cmd(5)

@read
def take(ctx,header,fields,buf,cap):
    try:
        tag,h,data,_=commands[count]
        assert fields==9 and len(data)<=cap
        for k,v in enumerate(h):header[k]=v
        if data:C.memmove(buf,data,len(data))
        return 1
    except BaseException as e:
        errors.append(repr(e))
        return -1

@reply
def complete(ctx,g,sequence,status,meta,fields,pixels,size):
    global count
    try:
        tag,h,data,expected=commands[count]
        assert (g,sequence)==(h[2],h[3])
        if isinstance(expected,tuple):
            assert fields==4 and meta[1]==h[7]
            assert size==status==4*meta[2]*meta[3] and size<=12000000
            state=(meta[:4],sha256(C.string_at(pixels,size)).hexdigest())
            entries=pairs.setdefault(expected,[])
            if entries:assert entries[0]==state
            entries.append(state)
        elif isinstance(expected,bytes):
            assert fields==4 and meta[:4]==[0,0,0,0] and size==status==len(expected)<=64
            assert C.string_at(pixels,size)==expected
        else:
            assert fields==size==0 and status==expected
    except BaseException as e:
        errors.append((tag,count,h[1:8],expected,status,fields,size,repr(e)))
    count+=1
    return 0

assert lib.blood_thread_enter()==0
rc=lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap=lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc==trap==0 and count==len(commands) and not errors,(rc,trap,count,errors)
assert all(len(v)==2 for v in pairs.values())
combined=sha256()
for key,entries in pairs.items():
    combined.update(str((key,entries)).encode('ascii'))
print('All metadata and pixel digest pairs',combined.hexdigest())
for k,v in pairs.items():
    if k[1] in (1,4,7) and k[3]=='before':
        print('Fixture pixels',v[0][0][2:],v[0][1])
print('PASS 090 unsupported-op control' if baseline else 'PASS host only',count,'commands',sum(c[1][1]==12 for c in commands),'button queries',
      sum(c[1][1]==12 and isinstance(c[-1],bytes) for c in commands),'IDs',len(pairs),'identical before/after frame pairs')
