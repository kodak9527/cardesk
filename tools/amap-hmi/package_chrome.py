"""Move only the right-hand status controls in AutoLite 9.1.0.600087.

Common and TbtPackage have separate GFrame name tables and view ID spaces.
Check the resource hash, first named view, target and dimension before writing.
"""
import hashlib
from struct import pack_into, unpack_from
from pathlib import Path
from zipfile import ZipFile


RESOURCE = "lib/armeabi-v7a/libcmb_Common.so"
BASE = "amap-high2-signed.apk"
TBT = "lib/armeabi-v7a/libcmb_TbtPackage.so"
TOP, MARGIN_TOP, VIEW_ID = 0x10800174, 0x1080015D, 0x10800022
INSET_0, INSET_24, INSET_80 = 0x20200000, 0x202000A3, 0x20200311
INSET_56, INSET_64 = 0x20200206, 0x2020025F
STATUS_MARGIN = 0x2020037F

# SHA-256, name table offset and first view ID for each resource.
RESOURCES = {
    RESOURCE: ("5d40ae7656d41409929986445407351a1fb130aa6e1ba42f04c1c5c8517c079d", 0x821A9E, 0x20700000),
    TBT: ("3252040e24f0eccc275f0fc8dbf77383dc4c97668335a39db25ac80df67aed30", 0x369BA, 0x40708000),
}

# First named view, layout offset, status container, attribute, original and new dimensions.
# Route and TBT pages already start 24 px below the map origin. Another 80 px
# would push the status row into the traffic overview. Add only 56 px there.
# Cruise shares fl_group_up with lanes and ADAS. Change only the status margin.
TARGETS = {
    RESOURCE: [
        ("fl_mainscreen_actionmap", 0x312477, "fl_group_up", TOP, INSET_24, INSET_80),
        ("fl_search_actionmap_default", 0xE6BE67, "ms_statusbar", TOP, INSET_24, INSET_80),
        ("fl_trip_actionmap_naviend", 0x9AE10E, "ms_statusbar", TOP, INSET_24, INSET_80),
        ("fl_trip_actionmap", 0x8696EC, "fl_div_status", MARGIN_TOP, STATUS_MARGIN, INSET_64),
        ("fl_trip_actionmap_cruise", 0x7276AA, "fl_group_status", MARGIN_TOP, STATUS_MARGIN, INSET_64),
        ("fl_trip_actionmap_route", 0xDDAF71, "ms_statusbar", TOP, INSET_0, INSET_56),
        ("fl_road_rescue", 0xB13E94, "ms_statusbar", TOP, INSET_0, INSET_80),
    ],
    TBT: [
        ("siv_ar_road_enlarge_rect_area", 0xD93F, "fl_div_status", TOP, INSET_0, INSET_56),
        ("fl_auto_cmpt_navi", 0x6F53B, "fl_div_status", TOP, INSET_0, INSET_56),
        ("fl_auto_cmpt_simple_navi", 0x8D4DC, "ms_statusbar", TOP, INSET_0, INSET_56),
    ],
}


def load_names(data, resource=RESOURCE):
    """The first offset is zero. Each consecutive pair bounds one name."""
    _, block, first_id = RESOURCES[resource]
    magic, size, version = unpack_from("<III", data, block)
    if (magic, version) != (0x518, 3):
        raise ValueError("Unexpected name block")
    count = unpack_from("<I", data, block + 32)[0]
    offsets = unpack_from(f"<{count}I", data, block + 36)
    pool = block + 36 + count*4
    if offsets[0] or pool + offsets[-1] > block + size:
        raise ValueError("Invalid name table")
    return {
        first_id + index: data[pool+start:pool+end].rstrip(b"\0").decode("utf-8")
        for index, (start, end) in enumerate(zip(offsets, offsets[1:]))
    }


def parse_block(data, offset):
    magic, size, version = unpack_from("<III", data, offset)
    if (magic, version) != (0x518, 3):
        raise ValueError("Unexpected GFrame block")
    words = unpack_from(f"<{size//4}I", data, offset)
    pos = 5 + words[4]*2  # numeric literals
    for _ in range(2):    # XML tag names and string literals
        pos += 2 + words[pos+1] + words[pos]//4
    pos += 1 + words[pos]
    n = words[pos]
    if pos + 1 + 3*n > len(words):
        raise ValueError("Unexpected GFrame attribute table")
    keys = words[pos+1:pos+1+n]
    types = words[pos+1+n:pos+1+2*n]
    values_at = pos+1+2*n
    return keys, types, words[values_at:values_at+n], values_at, n


def find_row(names, keys, values, n, want):
    """Index of the attribute row of the named view, or None."""
    starts = [k for k in range(n) if keys[k] == VIEW_ID]
    for index, start in enumerate(starts):
        if names.get(values[start]) != want:
            continue
        end = starts[index+1] if index+1 < len(starts) else n
        return start, end
    return None


def adjust(data, resource=RESOURCE):
    if hashlib.sha256(data).hexdigest() != RESOURCES[resource][0]:
        raise ValueError("Unrecognized AutoLite resource version")
    names = load_names(data, resource)
    out = bytearray(data)
    for page, offset, view, attribute, current, target in TARGETS[resource]:
        keys, types, values, values_at, n = parse_block(data, offset)
        if keys[0] != VIEW_ID or names.get(values[0]) != page:
            raise ValueError(f"Block {offset:x} is not page {page}")
        found = find_row(names, keys, values, n, view)
        if found is None:
            raise ValueError(f"View {view} not found in page {page}")
        start, end = found
        top = next((k for k in range(start+1, end) if keys[k] == attribute), None)
        if top is None:
            raise ValueError(f"View {view} in page {page} has no own position")
        if types[top] != 5 or values[top] != current:
            raise ValueError(f"Unexpected placement of {view} in page {page}")
        pack_into("<I", out, offset+4*(values_at+top), target)
        print(f"moved {page}/{view} top {hex(current)} -> {hex(target)}")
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
            elif name in RESOURCES:
                data = adjust(original.read(name), name)
            else:
                data = original.read(name)
            apk.writestr(item, data)
