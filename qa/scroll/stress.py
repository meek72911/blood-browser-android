from probe import trial,article,rich
import random
g=random.Random(967)
def sample(tags):
    text=["<p>","<p><strong>","<p><small>","<p><s>","<p><u>","<p><b>","<p><i>"]
    letters=["gŲy H20 q","पुणे ४२", "Cafe\u0301 Ts","ffi / jŴ","Dreijährig", "Ő ö Ĵ ĝ", "दृष्टि →"]
    block="<!doctype html><body><main>"
    for k in range(160):
        start=g.choice(text) if tags else "<p>"
        end="</"+start[4:-1]+">" if len(start)>3 else ""
        block+=start+g.choice(letters)+" · "+g.choice(letters)+end+"</p>"
    return (block+"</main></body>").encode()
mixed,plain=sample(True),sample(False)
n,bad=0,0
for k,doc in enumerate([plain,mixed]):
    print('random text',k)
    for base in [0,21,442,1203,2224,3565,4098,4687]:
        w,h=g.choice([(141,125),(149,138),(121,151),(130,160)])
        limit=h*3//4//4*4
        # All legal intervening y steps with current phase, including 4 px edges.
        a,b=trial(doc,w,h,base,11,range(4,limit,4))
        n+=a;bad+=b
print("random corpus",n,bad)
