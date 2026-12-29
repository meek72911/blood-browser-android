"""Run python3 qa/inline-png/device.py HOST_SO qa/device/inline.html."""
from pathlib import Path
from urllib.parse import unquote_to_bytes
import ctypes as C
from hashlib import sha256
import sys
if not __debug__:
    raise RuntimeError("Enable assertions")

p, n, i, u, l = C.c_void_p, C.c_size_t, C.c_int32, C.c_uint32, C.c_uint64
read = C.CFUNCTYPE(i, p, C.POINTER(l), n, p, n)
reply = C.CFUNCTYPE(i, p, l, l, i, C.POINTER(u), n, p, n)

class Transport(C.Structure):
    _fields_ = [('ctx',p), ('next',read), ('reply',reply)]

lib = C.CDLL(sys.argv[1])
lib.blood_reader_session_loop.argtypes = [C.POINTER(Transport)]
lib.blood_reader_session_loop.restype = i
commands = []
gen = 0
count = 0
errors = []
def cmd(op, expected=0, x=0, y=0, q=0, scroll=0, data=b'', g=None):
    commands.append((op,gen if g is None else g,x,y,q,scroll,data,expected))


doc = Path(sys.argv[2]).read_bytes()

for gen,q in enumerate([4,11,12],1):
    cmd(1,x=160,y=100,q=q,data=doc)
    cmd(2,q)
cmd(5)
@read
def take(ctx, header, fields, html, capacity):
    try:
        op,g,x,y,q,scroll,data,_ = commands[count]
        assert fields == 9 and len(data) <= capacity
        for pos, value in enumerate([1,op,g,count+1,x,y,q,scroll,len(data)]):
            header[pos] = value
        if data:
            C.memmove(html,data,len(data))
        return 1
    except BaseException as error:
        errors.append(repr(error))
        return -1

@reply
def complete(ctx, generation, seq, status, meta, fields, pixels, size):

    global count
    try:
        op,g,x,y,q,scroll,_,expected = commands[count]
        assert generation == g and seq == count+1

        if op==2:
            pw,ph=160*expected//4,100*expected//4
            assert fields==4 and meta[:4]==[100,0,pw,ph]
            assert size==status==pw*ph*4
            frame=C.string_at(pixels,size)
            side=64*expected//4
            color=frame[4*(pw+1):4*(pw+2)]
            print('DPR',expected/4,'side',side,'RGBA',list(color))
            assert color==bytes([22,123,98,255])
            white=bytes([255])*4
            row=color*side+white*(pw-side)
            assert frame==row*side+white*(pw*(ph-side))
        else:
            assert size==fields==status==0
    except BaseException as error:
        errors.append((count,expected,repr(error)))
    count+=1
    return 0
assert lib.blood_thread_enter() == 0
rc = lib.blood_reader_session_loop(C.byref(Transport(None,take,complete)))
trap = lib.blood_last_trap_code()
lib.blood_thread_leave()
assert rc == trap == 0 and not errors and count == len(commands), (rc,trap,count,errors)


print('PASS full frame CSS 64x64 green square, fixture SHA256',sha256(doc).hexdigest())
