"""Adjust the AutoLite 9.1.0.600087 compiled GFrame layout, never its code or shared dimensions."""
import hashlib
from struct import pack_into, unpack_from
from pathlib import Path
from zipfile import ZipFile

RESOURCE = "lib/armeabi-v7a/libcmb_Common.so"
BASE = "amap-high2-signed.apk"
SOURCE_HASH = "5d40ae7656d41409929986445407351a1fb130aa6e1ba42f04c1c5c8517c079d"
TOP, VIEW_ID = 0x10800174, 0x10800022
INSET_24, INSET_80 = 0x202000A3, 0x20200311
# Map page: fl_group_up owns only mc_ar, ms_statusbar and mc_close.
# Search and arrival give ms_statusbar its own absolute position.
# Never move a trip guidance container: it can also contain lane guidance.
TARGETS = {
    3220599: (0x20700AF5, 0x20700393),
    10150158: (0x2070099D, 0x207003D8),
    15122023: (0x20700BA2, 0x207003D8),
}

def adjust(data):
    if hashlib.sha256(data).hexdigest() != SOURCE_HASH:
        raise ValueError("Unrecognized AutoLite resource version")
    out = bytearray(data)
    for offset, (page, target) in TARGETS.items():
        magic, size, version = unpack_from("<III", data, offset)
        if (magic, version) != (0x518, 3):
            raise ValueError("Unexpected GFrame block")
        words = unpack_from(f"<{size//4}I", data, offset)
        pos = 5 + words[4]*2  # numeric literals
        for _ in range(2):    # XML tag names and string literals
            pos += 2 + words[pos+1] + words[pos]//4
        pos += 1 + words[pos]
        n = words[pos]
        keys = words[pos+1:pos+1+n]
        types = words[pos+1+n:pos+1+2*n]
        values_at = pos+1+2*n
        values = words[values_at:values_at+n]
        if (keys[0], values[0]) != (VIEW_ID, page):
            raise ValueError(f"Unexpected page {values[0]:x}")
        row = values.index(target)
        stop = next((k for k in range(row+1,n) if keys[k]==VIEW_ID), n)
        top = keys.index(TOP, row, stop)
        if keys[row] != VIEW_ID or types[top] != 5 or values[top] != INSET_24:
            raise ValueError("Unexpected placement")
        pack_into("<I", out, offset+4*(values_at+top), INSET_80)
    return out

if __name__ == "__main__":
    with ZipFile(BASE) as original, ZipFile("road-raw.apk", "w") as apk:
        for item in original.infolist():
            name = item.filename
            if name.startswith("META-INF/"):
                continue
            if name == "classes.dex":
                data = Path("road-primary.dex").read_bytes()
            elif name == "classes2.dex":
                data = Path("road-code/classes.dex").read_bytes()
            elif name == RESOURCE:
                data = adjust(original.read(name))
            else:
                data = original.read(name)
            apk.writestr(item, data)
