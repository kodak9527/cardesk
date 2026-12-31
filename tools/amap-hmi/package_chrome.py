"""Adjust the AutoLite 9.1.0.600087 compiled GFrame layout, never its code or shared dimensions.

The GFrame blocks live in lib/armeabi-v7a/libcmb_Common.so.  A block starts with
the page id and then one row per view: [view id][attribute...].  Positions are
absolute page coordinates; a view without its own position inherits the
position of the row above it in the tree.

View ids are internal to the layout engine (0x2070xxxx) and must not be
hard-coded: the engine keeps a name table inside the same library that maps
them to control names (fl_group_up, ms_statusbar, ...).  The patcher therefore
locates every row by control name and checks the page name, so a wrong id can
never be patched silently again.
"""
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
# Name table inside the library: magic/size/version header followed by the
# count of names and the table of end offsets into the string pool.
NAME_BLOCK, NAME_POOL = 0x821A9E, 0x825D76

# (page name, block offset, view name, expected current positionTop)
# Kept for reference only - these per-page offsets are NOT applied any more.
#
# They were an attempt to push the top-right status capsule below the car's
# notification bar by rewriting the compiled GFrame layout.  Two findings made
# that the wrong tool:
#   1. The navigation page draws its own two line status capsule from native
#      code.  It is not a GFrame view: ms_statusbar / fl_div_status /
#      fl_group_up of fl_trip_actionmap accept no layout change at all
#      (verified on the car by rewriting them in the live library).
#   2. Rewriting one page at a time only moves the symptom, it never removes
#      the overlap with the system bar.
# The status bar is now avoided for the whole map surface through the window
# insets (see CardeskFullscreenHelper), which covers every page at once.
REFERENCE_TARGETS = [
    ("fl_mainscreen_actionmap", 0x312477, "fl_group_up", INSET_24),
    ("fl_search_actionmap_default", 0xE6BE67, "ms_statusbar", INSET_24),
    ("fl_trip_actionmap_naviend", 0x9AE10E, "ms_statusbar", INSET_24),
    ("fl_trip_actionmap", 0x8696EC, "fl_div_status", INSET_0),
    ("fl_trip_actionmap_cruise", 0x7276AA, "fl_group_up", INSET_61),
    ("fl_trip_actionmap_route", 0xDDAF71, "ms_statusbar", INSET_0),
    ("fl_road_rescue", 0xB13E94, "ms_statusbar", INSET_0),
]

TARGETS = []


def load_names(data):
    """Control names of the layout engine, indexed by resource id."""
    magic, size, version = unpack_from("<III", data, NAME_BLOCK)
    if (magic, version) != (0x518, 3):
        raise ValueError("Unexpected name block")
    words = unpack_from(f"<{size//4}I", data, NAME_BLOCK)
    count = words[8]
    names, prev = [], 0
    for end in words[9:9+count]:
        names.append(data[NAME_POOL+prev:NAME_POOL+end].rstrip(b"\x00").decode("utf-8", "replace"))
        prev = end
    return names


def view_name(names, view_id):
    if (view_id >> 16) != 0x2070:
        return None
    index = (view_id & 0xFFFF) + 1
    return names[index] if 0 <= index < len(names) else None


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
        if view_name(names, values[start]) != want:
            continue
        end = starts[index+1] if index+1 < len(starts) else n
        return start, end
    return None


def adjust(data):
    if hashlib.sha256(data).hexdigest() != SOURCE_HASH:
        raise ValueError("Unrecognized AutoLite resource version")
    names = load_names(data)
    out = bytearray(data)
    for page, offset, view, current in TARGETS:
        keys, types, values, values_at, n = parse_block(data, offset)
        if view_name(names, values[0]) != page:
            raise ValueError(f"Block {offset:x} is not page {page}")
        found = find_row(names, keys, values, n, view)
        if found is None:
            raise ValueError(f"View {view} not found in page {page}")
        start, end = found
        top = next((k for k in range(start+1, end) if keys[k] == TOP), None)
        if top is None:
            raise ValueError(f"View {view} in page {page} has no own position")
        if types[top] != 5 or values[top] != current:
            raise ValueError(f"Unexpected placement of {view} in page {page}")
        pack_into("<I", out, offset+4*(values_at+top), INSET_80)
        print(f"moved {page}/{view} top {hex(current)} -> {hex(INSET_80)}")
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
