"""Populate quarantine from exact publisher-owned endpoints. No code loading."""
import hashlib, os, re, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
os.chdir(Path(__file__).resolve().parent)
if sys.argv[1:]!=['--pinned']: raise SystemExit('use --pinned to restore missing files')
def fetch(row):
    digest,name,url=row.split()
    if not re.fullmatch(r'[A-Za-z0-9._-]+\.(?:jar|aar)',name):raise ValueError(name)
    if not re.fullmatch(r'https://(?:dl\.google\.com/dl/android/maven2/androidx|repo\.maven\.apache\.org/maven2/(?:org|com))/[a-zA-Z0-9_./-]+\.(?:aar|jar)',url):raise ValueError(url)
    if name.replace('androidx-js','javascriptengine')!=url.split('/')[-1]:raise ValueError(name)
    p=Path('deps',name)
    if p.is_symlink(): raise ValueError(name)
    contents=p.read_bytes() if p.exists() else subprocess.check_output(
        ['curl','--proto','=https','-fsS','--max-filesize','8388608','--max-time','45','--retry','2','--retry-max-time','100',url])
    if hashlib.sha256(contents).hexdigest()!=digest:raise ValueError('digest mismatch '+name)
    if not p.exists():
        with p.open('xb') as f:f.write(contents)
    return digest+'  '+str(p)
rows=Path('dependencies.lock').read_text().splitlines()
if len(rows)!=18 or len({x.split()[1] for x in rows})!=18:raise ValueError('candidate graph differs')
Path('deps').mkdir(exist_ok=True)
with ThreadPoolExecutor(max_workers=5) as pool:
    for result in pool.map(fetch,rows):print(result,flush=True)
