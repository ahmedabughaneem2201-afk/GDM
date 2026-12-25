"""Index every Android source and build input, without copying third-party code."""
import hashlib, pathlib, re, subprocess, sys
repo = pathlib.Path(sys.argv[1])
tag = 'android-v0.4.0'
def git(*args):
    return subprocess.check_output(['git','-C',repo,*args])
assert git('rev-parse', tag+'^{}').decode().strip() == 'bd1f2df0f5d057f76e3674ea7c80006263a6af5a'
print('# Zajil Android inventory at bd1f2df\n')
for p in git('ls-tree','-r','--name-only',tag,'android','crates/zajil-android').decode().splitlines():
    data = git('show',tag+':'+p)
    print('*',p,'·',hashlib.sha256(data).hexdigest())
    if p.endswith(('.kt','.rs','.py','.kts')):
        names = re.findall(r'\b(?:class|object|interface|fun|fn|struct|enum|def)\s+([a-zA-Z_][a-zA-Z_0-9]*)',data.decode())
        print('  ', ', '.join(dict.fromkeys(names)))
