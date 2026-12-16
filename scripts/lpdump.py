#!/usr/bin/env python3
"""Read and extract Android dynamic-partition (liblp) metadata from a raw super image.

The HiBreak's `super` is a plain 12 GiB dump (no sparse wrapper), so the liblp
structures can be read in place.  This tool does three things:

    lpdump.py super.bin                      # geometry + partition table
    lpdump.py super.bin --json               # the same, machine-readable
    lpdump.py super.bin --extract vendor_a=vendor.img [...]
    lpdump.py super.bin --extract-all DIR    # every LINEAR partition

Only LINEAR extents are supported for extraction (that is all this device has;
ZERO extents are reported and written as zeros).

Format reference: system/core/fs_mgr/liblp/metadata_format.h (AOSP 13+).
Offsets are little-endian and fixed by the struct layout; entry sizes come from
the header's table descriptors, so minor-version changes are tolerated.
"""

import argparse
import hashlib
import json
import os
import struct
import sys

RESERVED_BYTES = 4096
# liblp lays out: reserved | primary geometry | backup geometry | metadata slots
GEOMETRY_SIZE = 4096
GEOMETRY_MAGIC = 0x616C4467
HEADER_MAGIC = 0x414C5030
SECTOR = 512

TARGET_LINEAR = 0
TARGET_ZERO = 1

GROUP_NAMES = {
    "default": "<default>",
}


def u32(b, o):
    return struct.unpack_from("<I", b, o)[0]


def u64(b, o):
    return struct.unpack_from("<Q", b, o)[0]


def cstr(raw):
    return raw.split(b"\0", 1)[0].decode("utf-8", "replace")


class Extent:
    __slots__ = ("index", "num_sectors", "target_type", "target_data", "target_source", "target_byte")

    def __init__(self, index, num_sectors, target_type, target_data, target_source):
        self.index = index
        self.num_sectors = num_sectors
        self.target_type = target_type
        self.target_data = target_data
        self.target_source = target_source
        self.target_byte = None

    @property
    def size(self):
        return self.num_sectors * SECTOR


class Partition:
    def __init__(self, name, attributes, first_extent_index, num_extents, group_index):
        self.name = name
        self.attributes = attributes
        self.first_extent_index = first_extent_index
        self.num_extents = num_extents
        self.group_index = group_index
        self.extents = []

    @property
    def size(self):
        return sum(e.size for e in self.extents)


def read_geometry(f, size):
    f.seek(RESERVED_BYTES)
    geo = f.read(GEOMETRY_SIZE)
    if len(geo) < 52:
        raise SystemExit("super image too small for a geometry struct")
    magic = u32(geo, 0)
    if magic != GEOMETRY_MAGIC:
        # Some images only carry the backup geometry block.
        f.seek(RESERVED_BYTES + GEOMETRY_SIZE)
        geo = f.read(GEOMETRY_SIZE)
        magic = u32(geo, 0) if len(geo) >= 4 else 0
    if magic != GEOMETRY_MAGIC:
        raise SystemExit(
            "no liblp geometry at offset %d (magic 0x%08x). Is the dump sparse "
            "or offset? Try simg2img first." % (RESERVED_BYTES, magic)
        )
    return {
        "struct_size": u32(geo, 4),
        "metadata_max_size": u32(geo, 40),
        "metadata_slot_count": u32(geo, 44),
        "logical_block_size": u32(geo, 48),
        "source_size": size,
    }


def read_metadata(f, geo, slot):
    base = RESERVED_BYTES + 2 * GEOMETRY_SIZE + geo["metadata_max_size"] * slot
    off = base + geo["metadata_max_size"] * slot
    if off + 256 > geo["source_size"]:
        raise SystemExit("metadata slot %d is past the end of the image" % slot)
    f.seek(off)
    hdr = f.read(256)
    if u32(hdr, 0) != HEADER_MAGIC:
        raise SystemExit("slot %d: bad metadata header magic 0x%08x" % (slot, u32(hdr, 0)))

    meta = {
        "slot": slot,
        "major": struct.unpack_from("<H", hdr, 4)[0],
        "minor": struct.unpack_from("<H", hdr, 6)[0],
        "header_size": u32(hdr, 8),
        "tables_size": u32(hdr, 44),
    }

    # header_checksum is sha256 over the header with that field zeroed.
    claimed = hdr[12:44]
    zeroed = bytearray(hdr[: meta["header_size"]])
    zeroed[12:44] = b"\0" * 32
    meta["header_checksum_ok"] = hashlib.sha256(bytes(zeroed)).digest() == claimed

    # tables_checksum covers the table blob that follows the header.
    f.seek(off + meta["header_size"])
    tables = f.read(meta["tables_size"])
    meta["tables_checksum_ok"] = hashlib.sha256(tables).digest() == hdr[48:80]

    def table(idx_offset):
        t_off = u32(hdr, idx_offset)
        t_num = u32(hdr, idx_offset + 4)
        t_size = u32(hdr, idx_offset + 8)
        return t_off, t_num, t_size

    p_off, p_num, p_size = table(80)
    e_off, e_num, e_size = table(92)
    g_off, g_num, g_size = table(104)

    meta["partitions"] = []
    for i in range(p_num):
        o = p_off + i * p_size
        name = cstr(tables[o : o + 36])
        part = Partition(
            name,
            u32(tables, o + 36),
            u32(tables, o + 40),
            u32(tables, o + 44),
            u32(tables, o + 48),
        )
        meta["partitions"].append(part)

    extents = []
    for i in range(e_num):
        o = e_off + i * e_size
        extents.append(
            Extent(
                i,
                u64(tables, o),
                u32(tables, o + 8),
                u64(tables, o + 12),
                u32(tables, o + 20),
            )
        )

    groups = []
    for i in range(g_num):
        o = g_off + i * g_size
        groups.append(
            {
                "name": cstr(tables[o : o + 36]),
                "flags": u32(tables, o + 36),
                "maximum_size": u64(tables, o + 40),
            }
        )
    meta["groups"] = groups

    for part in meta["partitions"]:
        part.extents = extents[part.first_extent_index : part.first_extent_index + part.num_extents]

    unit = resolve_extent_units(meta, geo)
    meta["extent_unit"] = unit
    for e in extents:
        if e.target_type == TARGET_LINEAR:
            e.target_byte = e.target_data * unit
    return meta


def slot_candidates(geo):
    return list(range(geo["metadata_slot_count"]))


def pick_slot(f, geo, want):
    if want is not None:
        return read_metadata(f, geo, want)
    best = None
    for slot in slot_candidates(geo):
        try:
            m = read_metadata(f, geo, slot)
        except SystemExit:
            continue
        # Prefer a slot with a valid tables checksum and tables present.
        if m["tables_checksum_ok"] and (best is None or m["partitions"]):
            return m
        if best is None:
            best = m
    if best is None:
        raise SystemExit("no readable metadata slot")
    return best


def metadata_region_end(geo):
    # primary geometry + backup geometry + primary slots + backup slots
    return RESERVED_BYTES + 2 * GEOMETRY_SIZE + 2 * geo["metadata_max_size"] * geo["metadata_slot_count"]


def resolve_extent_units(meta, geo):
    """Decide whether LINEAR target_data is in bytes or 512-byte sectors.

    liblp documents bytes, but this device's stock super was written by a tool
    that stored sectors (0x15c000 * 512 == 0x2b800000, the extent offset lpdump
    reports).  Pick the unit under which every extent starts outside the
    metadata region, fits in the image and does not overlap another extent.
    """
    linear = [e for p in meta["partitions"] for e in p.extents if e.target_type == TARGET_LINEAR]
    if not linear:
        return 1

    start_meta = metadata_region_end(geo)
    size = geo["source_size"]

    def ok(unit):
        spans = []
        for e in linear:
            start = e.target_data * unit
            if start < start_meta or start + e.size > size:
                return False
            spans.append((start, start + e.size))
        spans.sort()
        return all(spans[i][1] <= spans[i + 1][0] for i in range(len(spans) - 1))

    if ok(1):
        return 1
    if ok(SECTOR):
        return SECTOR
    raise SystemExit("linear extents fit no known unit (bytes or sectors); corrupt metadata?")


def group_name(meta, index):
    if 0 <= index < len(meta["groups"]):
        return meta["groups"][index]["name"]
    return str(index)


def human(n):
    for unit in ("B", "KiB", "MiB", "GiB"):
        if n < 1024 or unit == "GiB":
            return "%.2f %s" % (n, unit) if unit != "B" else "%d B" % n
        n /= 1024.0


def list_table(meta, geo):
    print("geometry: max=%d slots=%d block=%d image=%s" % (
        geo["metadata_max_size"], geo["metadata_slot_count"],
        geo["logical_block_size"], human(geo["source_size"])))
    print("metadata: slot=%d version=%d.%d checksums=%s/%s extents=%s" % (
        meta["slot"], meta["major"], meta["minor"],
        "ok" if meta["header_checksum_ok"] else "BAD",
        "ok" if meta["tables_checksum_ok"] else "BAD",
        "bytes" if meta["extent_unit"] == 1 else "sectors"))
    for g in meta["groups"]:
        print("group %-16s max=%s" % (g["name"], human(g["maximum_size"]) if g["maximum_size"] < (1 << 63) else "unlimited"))
    print()
    print("%-18s %-12s %10s %10s  %s" % ("partition", "group", "size", "sectors", "extents"))
    total = 0
    for p in sorted(meta["partitions"], key=lambda x: x.name):
        total += p.size
        ext = ", ".join(
            "@0x%x" % e.target_byte if e.target_type == TARGET_LINEAR else "ZERO"
            for e in p.extents)
        print("%-18s %-12s %10s %10d  %s" % (
            p.name, group_name(meta, p.group_index), human(p.size),
            sum(e.num_sectors for e in p.extents), ext or "-"))
    print()
    print("%d partitions, %s allocated" % (len(meta["partitions"]), human(total)))


def extract(f, part, out_path):
    tmp = out_path + ".part"
    with open(tmp, "wb") as out:
        for e in part.extents:
            if e.target_type == TARGET_ZERO:
                remaining = e.size
                zeros = b"\0" * (1024 * 1024)
                while remaining:
                    n = min(remaining, len(zeros))
                    out.write(zeros[:n])
                    remaining -= n
            elif e.target_type == TARGET_LINEAR:
                f.seek(e.target_byte)
                remaining = e.size
                while remaining:
                    chunk = f.read(min(remaining, 8 * 1024 * 1024))
                    if not chunk:
                        raise SystemExit("%s: short read inside extent" % part.name)
                    out.write(chunk)
                    remaining -= len(chunk)
            else:
                raise SystemExit("%s: unsupported target_type %d" % (part.name, e.target_type))
    os.replace(tmp, out_path)
    return os.path.getsize(out_path)


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("image")
    ap.add_argument("--slot", type=int, default=None)
    ap.add_argument("--json", action="store_true")
    ap.add_argument("--extract", action="append", default=[], metavar="NAME=PATH")
    ap.add_argument("--extract-all", metavar="DIR", default=None)
    args = ap.parse_args()

    with open(args.image, "rb") as f:
        size = os.path.getsize(args.image)
        geo = read_geometry(f, size)
        meta = pick_slot(f, geo, args.slot)

        if args.json:
            print(json.dumps({
                "geometry": geo,
                "slot": meta["slot"],
                "version": [meta["major"], meta["minor"]],
                "groups": meta["groups"],
                "partitions": [{
                    "name": p.name,
                    "group": group_name(meta, p.group_index),
                    "size": p.size,
                    "sectors": sum(e.num_sectors for e in p.extents),
                    "extents": [{
                        "num_sectors": e.num_sectors,
                        "target_type": e.target_type,
                        "target_data": e.target_data,
                        "target_source": e.target_source,
                    } for e in p.extents],
                } for p in meta["partitions"]],
            }, indent=2))
        else:
            list_table(meta, geo)

        by_name = {p.name: p for p in meta["partitions"]}
        for spec in args.extract:
            if "=" not in spec:
                raise SystemExit("--extract wants NAME=PATH, got %r" % spec)
            name, path = spec.split("=", 1)
            if name not in by_name:
                raise SystemExit("no such partition: %s" % name)
            n = extract(f, by_name[name], path)
            print("extracted %s -> %s (%s)" % (name, path, human(n)))

        if args.extract_all:
            os.makedirs(args.extract_all, exist_ok=True)
            for p in meta["partitions"]:
                path = os.path.join(args.extract_all, p.name + ".img")
                n = extract(f, p, path)
                print("extracted %s -> %s (%s)" % (p.name, path, human(n)))


if __name__ == "__main__":
    sys.exit(main())
