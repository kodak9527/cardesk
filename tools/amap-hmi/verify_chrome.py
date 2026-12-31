"""Check the signed APK rather than trusting source replacement counts."""
import subprocess
from zipfile import ZipFile
from package_chrome import BASE, RESOURCE, adjust

apk = "amap-hmi3.apk"
with ZipFile(BASE) as base, ZipFile(apk) as result:
    if result.testzip():
        raise ValueError("Bad zip entry")
    files = {n for n in base.namelist() if not n.startswith("META-INF/")}
    assert files == {n for n in result.namelist() if not n.startswith("META-INF/")}
    changed = {n for n in files if result.getinfo(n).CRC != base.getinfo(n).CRC}
    expected = {"classes.dex", "classes2.dex"}
    if adjust(base.read(RESOURCE)) != base.read(RESOURCE):
        expected.add(RESOURCE)
    assert changed == expected, changed
    assert result.read(RESOURCE) == adjust(base.read(RESOURCE))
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
