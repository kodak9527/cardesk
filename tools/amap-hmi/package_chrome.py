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
INSET_61, INSET_0 = 0x2020003D, 0x20200000
TOP_STATUS = 0x207004CD       # cl_top_status_ar
# offset -> (page id, view id, expected current gf_positionTop inset)
# The map, search and arrival pages carry the status bar in the group that also
# owns the car icon. The route and cruise pages show the same GPS status bar but
# pin it with a different inset, so each of them needs its own entry.
TARGETS = {
    3220599: (0x20700AF5, 0x20700393, INSET_24),
    10150158: (0x2070099D, 0x207003D8, INSET_24),
    15122023: (0x20700BA2, 0x207003D8, INSET_24),
    0x8696EC: (0x2070039F, 0x20700393, INSET_61),
    0x7276AA: (0x20700A80, 0x20700393, INSET_61),
    0x11DD826: (0x2070081D, 0x2070040B, INSET_0),
}
# The top status bar of the driving pages is pinned flush against the top edge
# and therefore collides with the vehicle notification bar. Move every instance
# below the notification bar.
for _off, _page in (
    (0x0F24F1, 0x20700AB9), (0x171981, 0x20700AB9),
    (0x260383, 0x20700B6A), (0x88390B, 0x20700B6A),
    (0x48AFBA, 0x207008A2), (0x748855, 0x207008A2),
    (0x6BB12C, 0x207003A7), (0x12AD4A1, 0x207003A7),
    (0x7DF0A6, 0x207008D7), (0xDE08EB, 0x207008D7),
    (0x944FC5, 0x20700AFC), (0xC0D7B7, 0x207009A9),
    (0xF2AADC, 0x20700C3C), (0x11741CF, 0x20700AF9),
    (0x11DACB5, 0x20700C83),
):
    TARGETS[_off] = (_page, TOP_STATUS, INSET_0)


def adjust(data):
    if hashlib.sha256(data).hexdigest() != SOURCE_HASH:
        raise ValueError("Unrecognized AutoLite resource version")
    out = bytearray(data)
    skipped = []
    for offset, (page, target, current) in TARGETS.items():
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
        # Anchor on the view's own id row. The same id can also appear as an
        # ordinary attribute value, so the first occurrence is not reliable.
        row = next((k for k in range(n) if keys[k] == VIEW_ID and values[k] == target), None)
        if row is None:
            raise ValueError(f"View {target:x} not found in page {page:x}")
        stop = next((k for k in range(row+1,n) if keys[k]==VIEW_ID), n)
        top = next((k for k in range(row, stop) if keys[k]==TOP), None)
        if top is None:
            skipped.append((hex(offset), hex(page), hex(target)))
            continue
        if types[top] != 5 or values[top] != current:
            raise ValueError("Unexpected placement")
        pack_into("<I", out, offset+4*(values_at+top), INSET_80)
    if skipped:
        print("skipped targets without own position:", skipped)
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