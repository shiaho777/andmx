import argparse
import hashlib
import json
import mmap
from pathlib import Path
import struct
import zipfile

LIMIT = 160 * 1024 * 1024
MAGIC = b"AMX1"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def data_ranges(path, data):
    with zipfile.ZipFile(path) as archive:
        for entry in sorted(archive.infolist(), key=lambda e: e.header_offset):
            if entry.compress_size < 512:
                continue
            offset = entry.header_offset
            name, extra = struct.unpack_from("<HH", data, offset + 26)
            start = offset + 30 + name + extra
            end = start + entry.compress_size
            if end > len(data):
                raise ValueError("Invalid APK entry")
            yield start, end


def generate(base, target, patch):
    for apk in (base, target):
        if not 0 < apk.stat().st_size <= LIMIT or apk.resolve() == patch.resolve():
            raise ValueError("Invalid APK input")
    with base.open("rb") as a, target.open("rb") as b, mmap.mmap(a.fileno(), 0, access=mmap.ACCESS_READ) as old, \
            mmap.mmap(b.fileno(), 0, access=mmap.ACCESS_READ) as new:
        blocks = {digest(memoryview(old)[start:end]): start for start, end in data_ranges(base, old)}
        with patch.open("wb") as out:
            out.write(MAGIC)
            cursor = 0
            for start, end in data_ranges(target, new):
                offset = blocks.get(digest(memoryview(new)[start:end]))
                if offset is None or start < cursor:
                    continue
                if start > cursor:
                    out.write(struct.pack(">i", start - cursor))
                    out.write(memoryview(new)[cursor:start])
                out.write(struct.pack(">iI", start - end, offset))
                cursor = end
            if cursor < len(new):
                out.write(struct.pack(">i", len(new) - cursor))
                out.write(memoryview(new)[cursor:])
            out.write(struct.pack(">i", 0))
        return dict(baseSha256=digest(old), sha256=digest(patch.read_bytes()), file=patch.name,
                    bytes=patch.stat().st_size, targetBytes=len(new), targetSha256=digest(new))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("base", type=Path)
    parser.add_argument("target", type=Path)
    parser.add_argument("patch", type=Path)
    parser.add_argument("--manifest", type=Path)
    args = parser.parse_args()
    info = generate(args.base, args.target, args.patch)
    print(f"Delta {info['bytes']} / {info['targetBytes']} bytes, saving {1-info['bytes']/info['targetBytes']:.1%}")
    if args.manifest:
        manifest = json.loads(args.manifest.read_text())
        if manifest["sha256"] != info.pop("targetSha256"):
            raise ValueError("Target does not match release manifest")
        if info["bytes"] * 10 < info["targetBytes"] * 9:
            manifest["delta"] = info
            args.manifest.write_text(json.dumps(manifest, indent=2) + "\n")
            with (args.manifest.parent / "SHA256SUMS").open("a") as sums:
                sums.write(f"{info['sha256']}  {args.patch.name}\n")
        else:
            args.patch.unlink()


if __name__ == "__main__":
    main()
