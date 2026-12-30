"""Check public third-party Maven coordinates from packaged application jars."""
import hashlib
import json
from pathlib import Path
import sys
from urllib.request import Request, urlopen
from zipfile import ZipFile

repository = Path(sys.argv[1]) if len(sys.argv)>1 else Path.home()/".m2/repository"
wanted = {}
apps = list(Path("services").glob("*/target/*-SNAPSHOT.jar"))
if len(apps)!=10:
    sys.exit("Build all ten applications before runtime inventory")
for app in apps:
    with ZipFile(app) as jar:
        for path in jar.namelist():
            if not path.startswith("BOOT-INF/lib/") or not path.endswith(".jar"):
                continue
            name = Path(path).name
            if name.startswith("media-core-"):
                continue
            wanted[name] = hashlib.sha256(jar.read(path)).digest()
packages = set()
for jar in repository.rglob("*.jar"):
    if jar.name not in wanted or hashlib.sha256(jar.read_bytes()).digest()!=wanted[jar.name]:
        continue
    *group,artifact,version,_=jar.relative_to(repository).parts
    if not group or ".".join(group).startswith("org.ecotrack"):
        continue
    packages.add((".".join(group)+":"+artifact,version))
    del wanted[jar.name]
for loader in repository.glob("org/springframework/boot/spring-boot-loader-tools/*/*.jar"):
    version=loader.parent.name
    name=f"spring-boot-jarmode-tools-{version}.jar"
    if name in wanted:
        with ZipFile(loader) as archive:
            if hashlib.sha256(archive.read("META-INF/jarmode/spring-boot-jarmode-tools.jar")).digest()==wanted[name]:
                packages.add(("org.springframework.boot:spring-boot-jarmode-tools",version))
                del wanted[name]
if wanted:
    sys.exit(f"Unresolved packaged dependencies: {list(wanted)}")
print(f"Inventory: {len(packages)} packaged third-party coordinates",flush=True)
if "--inventory" in sys.argv:
    sys.exit(0)
queries=[dict(package=dict(name=name,ecosystem="Maven"),version=version) for name,version in sorted(packages)]
findings=0
for offset in range(0,len(queries),100):
    batch=queries[offset:offset+100]
    request=Request("https://api.osv.dev/v1/querybatch",data=json.dumps(dict(queries=batch)).encode(),headers={"Content-Type":"application/json"})
    try:
        with urlopen(request,timeout=20) as reply:
            results=json.load(reply)["results"]
    except (OSError, ValueError, KeyError):
        sys.exit("Advisory lookup unavailable. Runtime vulnerability status unknown.")
    if len(results)!=len(batch) or any(r.get("next_page_token") for r in results):
        sys.exit("Incomplete vulnerability response")
    for q,r in zip(batch,results):
        for advisory in r.get("vulns",[]):
            findings+=1
            print(q["package"]["name"],q["version"],advisory["id"])
print("Advisory matches:",findings)
sys.exit(int(findings>0))
