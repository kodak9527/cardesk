"""Check the signed APK rather than trusting source replacement counts."""
import hashlib
import subprocess
from zipfile import ZipFile
from package_chrome import BASE, RESOURCE, TBT

# Pin the complete layout output independently of the patcher's target list.
# A missing target, a change to a sibling or a disabled patch must fail the build.
layouts = {
    RESOURCE: "bef973563e60e69f6f92ae3649c6836c885e430e42a5f65c34683975d83f0208",
    TBT: "37e90f2c0e52d4b56f604d7cdef4c99cc2861b99f34ab19d877f785bc6d3fca4",
}

apk = "amap-hmi3.apk"
with ZipFile(BASE) as base, ZipFile(apk) as result:
    if result.testzip():
        raise ValueError("Bad zip entry")
    files = {n for n in base.namelist() if not n.startswith("META-INF/")}
    assert files == {n for n in result.namelist() if not n.startswith("META-INF/")}
    changed = {n for n in files if result.getinfo(n).CRC != base.getinfo(n).CRC}
    expected = {"classes.dex", "classes2.dex", RESOURCE, TBT}
    assert changed == expected, changed
    for name, digest in layouts.items():
        if hashlib.sha256(result.read(name)).hexdigest() != digest:
            raise ValueError(f"Incorrect status bar layout in {name}")
    for dex in ["classes.dex", "classes2.dex"]:
        data = result.read(dex)
        assert b"CodeskChrome" not in data and b"CardeskSerialLocation" not in data
        assert b"Lcom/autonavi/amapauto/CardeskChrome;" in data

def methods(dex):
    return set(subprocess.check_output(
        ["java","-cp","*","org.jf.baksmali.Main","list","methods",apk+"/"+dex],
        encoding="utf-8",errors="replace").splitlines())

primary = methods("classes.dex")
secondary = methods("classes2.dex")
prefixes = ("Lcom/autonavi/amapauto/Cardesk", "Lcom/cardesk/hmi/")
links = {m for m in primary if m.startswith(prefixes)}
assert len(links) == 8 and links <= secondary, links
assert "Lcom/cardesk/hmi/Hmi;->observeGps(Landroid/location/LocationListener;Landroid/location/Location;)V" in links
assert "Landroid/view/View;->setSystemUiVisibility(I)V" not in primary
for m in sorted(links):
    print("Verified",m)
