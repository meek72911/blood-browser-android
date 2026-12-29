"""Reproduce the 096 97-position control and compare exact physical splits."""
from probe import article,render
import hashlib
ys=[*range(0,577,12),*range(564,-1,-12)]
seed=[0,450,900,448,896]
assert len(ys)==97
seen={}
bad_old=[]
bad_new=[]
tracehash=hashlib.sha256()
def receive(y,pitch,pixels,page):
    if len(seen)<len(seed):
        seen[y]=pixels
        return
    tracehash.update(pixels)
    # Forced 096 crop, never enabled on fractional screens.
    row=y
    old=[]
    while row<y+601:
        tile=min(offset for offset in [0,450,900] if offset<=row<offset+601)
        end=min(y+601,tile+601)
        first=((row-tile)*11+3)//4
        last=((end-tile)*11+3)//4
        old.append(seen[tile][first*pitch:last*pitch])
        row=end
    if b"".join(old)!=pixels:bad_old.append(y)
    # Reuse only matching residues. Use the whole tile unchanged at an exact start.
    a=448*(y//448)
    if y==a:new=seen[y]
    else:
        b=a+448
        assert a<y<b and (y-a)%4==0 and (b-y)%4==0
        skip=(y-a)//4*11
        cut=(b-y)//4*11
        new=seen[a][skip*pitch:(skip+cut)*pitch]+seen[b][:(1653-cut)*pitch]
    if new!=pixels:bad_new.append(y)
render(article,393,601,11,seed+ys,receive)
print("Native direct reference",tracehash.hexdigest())
print("2.75x rows 393x601 CSS 1081x1653 physical",len(ys),"legacy forced mismatches",len(bad_old),"physical split mismatches",len(bad_new))
assert tracehash.hexdigest()=="cb0345bdc399ca08458917a3de9ad3f435c82783a4f2d892bd48d280d728b582"
assert len(bad_old)==91 and not bad_new
