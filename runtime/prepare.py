"""Materialize verified Android runtime dependencies. No binary downloads by default."""
import hashlib, io, re, subprocess, sys, zipfile, pathlib, xml.etree.ElementTree as ET
if not __debug__:raise RuntimeError('assertions required')
P=pathlib.Path
here=P(__file__).resolve().parent
deps=P(sys.argv[1])
out=P(sys.argv[2])
assets=out/'assets'
assets.mkdir()
deps.mkdir(exist_ok=True,parents=True)
packages={'androidx.javascriptengine','androidx.core','androidx.lifecycle','androidx.versionedparcelable'}
owners={}
paths=[]
for line in (here/'dependencies.lock').read_text().splitlines():
    digest,name,url=line.split()
    assert re.fullmatch(r'[a-zA-Z0-9_.-]+\.(jar|aar)',name)
    assert url.startswith(('https://dl.google.com/dl/android/maven2/','https://repo.maven.apache.org/maven2/'))
    file=deps/name
    if not file.exists() and sys.argv[3:]==['--fetch']:
        pending=out/(name+'.download')
        subprocess.run(['curl','--proto','=https','-fsSL','--max-time','60',url,'-o',str(pending)],check=True)
        assert hashlib.sha256(pending.read_bytes()).hexdigest()==digest,name
        with file.open('xb') as f:f.write(pending.read_bytes())
    data=file.read_bytes()
    assert hashlib.sha256(data).hexdigest()==digest,name
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        assert z.testzip() is None
        for i,path in enumerate(z.namelist()):
            if re.search(r'(^|/)(LICENSE|NOTICE|COPYING)(\.[^/]+)?$',path,re.I):
                (assets/(name+'-'+str(i)+'-'+P(path).name)).write_bytes(z.read(path))
        if name.endswith('.aar'):
            root=ET.fromstring(z.read('AndroidManifest.xml'))
            package=root.get('package')
            packages.remove(package)
            assert set(e.tag for e in root)<= {'uses-sdk','application'}
            assert not any(list(e) for e in root)
            assert not any(n.startswith('libs/') and n.endswith('.jar') for n in z.namelist())
            for n in z.namelist():
                if n.startswith('res/') and not n.endswith('/'):
                    assert '..' not in P(n).parts
                    target=out/package/n
                    target.parent.mkdir(parents=True,exist_ok=True)
                    target.write_bytes(z.read(n))
            data=z.read('classes.jar')
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        for path in jar.namelist():
            if path.endswith('.class') and not path.endswith('module-info.class'):
                assert path not in owners,(path,owners.get(path),name)
                owners[path]=name
    dest=out/'libs'/(name+'.jar')
    dest.write_bytes(data)
    paths.append(name)
assert len(paths)==18 and not packages
for path in ['androidx/javascriptengine/JavaScriptSandbox','androidx/javascriptengine/JavaScriptIsolate',
             'com/google/common/util/concurrent/ListenableFuture','androidx/core/content/ContextCompat',
             'androidx/concurrent/futures/CallbackToFutureAdapter','kotlin/Unit']:
    assert path+'.class' in owners,path
print('PASS',len(paths),'pinned artifacts,',len(owners),'unique classes, four reviewed AAR manifests')
