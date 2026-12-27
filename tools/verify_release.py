import argparse
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import time
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
VERSION = re.compile(r"(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-preview\.([1-9]\d*))?")
NOTES = ["CHANGELOG.md", "app/src/main/assets/product/changelog.en.txt", "app/src/main/assets/product/changelog.zh.txt"]


def require(condition, message):
    if not condition:
        raise ValueError(message)


def versions(root=ROOT):
    rows = []
    previous = ()
    for line in (root / "release/versions.properties").read_text().splitlines():
        name, code = line.split("=")
        match = VERSION.fullmatch(name)
        require(match and re.fullmatch("[1-9][0-9]*", code), f"Invalid release entry {line}")
        major, minor, patch, preview = match.groups()
        key = (int(major), int(minor), int(patch), preview is None, int(preview or 0))
        require(key > previous and (int(rows[-1][1]) if rows else 1) < int(code) <= 2100000000,
                f"Versions and codes must increase at {line}")
        previous = key
        rows.append((name, code))
    require(len(rows) >= 2 and rows[0] == ("1.0.0", "4"), "Missing published 1.0.0=4 baseline")
    headings = None
    for file in NOTES:
        parts = re.split(r"^## (.+)$", (root / file).read_text(), flags=re.M)
        names = parts[1::2]
        require(names[:len(rows)] == [name for name, _ in reversed(rows)]
                and len(set(names)) == len(names) and all(body.strip() for body in parts[2::2])
                and (headings is None or headings == names), f"Release notes mismatch in {file}")
        headings = names
    return rows


def verify_library(name, elf):
    require(name.startswith("lib/arm64-v8a/") and elf.startswith(b"\x7fELF\x02\x01")
            and struct.unpack_from("<H", elf, 18)[0] == 183, f"Expected AArch64 ELF in {name}")
    offset = struct.unpack_from("<Q", elf, 32)[0]
    size, count = struct.unpack_from("<HH", elf, 54)
    loads = 0
    for i in range(count):
        fields = struct.unpack_from("<IIQQQQQQ", elf, offset + i * size)
        if fields[0] == 1:
            loads += 1
            require(fields[-1] >= 16384 and (fields[2] - fields[3]) % 16384 == 0,
                    f"Invalid 16 KB alignment in {name}")
    require(loads, f"No load segment in {name}")


def verify_startup(manifest):
    require("androidx.emoji2.text.EmojiCompatInitializer" not in manifest,
            "Release must not auto-load emoji fonts from an external provider")
    for initializer in ("androidx.lifecycle.ProcessLifecycleInitializer",
                        "androidx.profileinstaller.ProfileInstallerInitializer"):
        require(initializer in manifest, f"Missing startup initializer: {initializer}")


def verify_apk(apk, tools, name, code):
    metadata = subprocess.check_output([tools / "aapt", "dump", "badging", apk], text=True)
    require(metadata.startswith(f"package: name='com.andmx' versionCode='{code}' versionName='{name}'")
            and "sdkVersion:'26'" in metadata and "targetSdkVersion:'34'" in metadata
            and "application-debuggable" not in metadata, "Release metadata mismatch")
    verify_startup(subprocess.check_output(
        [tools / "aapt", "dump", "xmltree", apk, "AndroidManifest.xml"], text=True))
    subprocess.run([tools / "zipalign", "-c", "-P", "16", "4", apk], check=True)
    with ZipFile(apk) as archive:
        files = archive.namelist()
        required = ["lib/arm64-v8a/liblinux_runtime.so", "lib/arm64-v8a/libqemu-system-aarch64.so"]
        prefix = "assets/linux-runtime/"
        required += [prefix + f for f in ("boot.version", "runtime.properties", "disk.template",
                                         "vmlinuz", "initramfs", "keymaps/en-us")]
        require(len(files) == len(set(files)), "Duplicate APK entries")
        for path in required:
            require(archive.getinfo(path).file_size > 0, f"Empty {path}")
        digest = hashlib.sha256(archive.read(prefix + "vmlinuz"))
        digest.update(archive.read(prefix + "initramfs"))
        require(archive.read(prefix + "boot.version").decode().strip() == digest.hexdigest()
                and "boot=" + digest.hexdigest() in archive.read(prefix + "runtime.properties").decode().splitlines(),
                "Boot asset digest mismatch")
        for file in files:
            require("libproot" not in file and "libtalloc" not in file, f"Legacy runtime in {file}")
            if file.startswith("lib/") and file.endswith(".so"):
                verify_library(file, archive.read(file))
        for file in NOTES[1:]:
            require(archive.read(file.removeprefix("app/src/main/")) == (ROOT / file).read_bytes(),
                    f"Stale bundled changelog {file}")
    return hashlib.sha256(apk.read_bytes()).hexdigest()


def signer(apk, tools):
    result = subprocess.check_output([tools / "apksigner", "verify", "--print-certs", apk], text=True)
    cert, = re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]{64})", result)
    return cert.lower()


def verify_manifest(apk, tools, name, code, digest, expected, tag):
    data = json.loads((apk.parent / "release-manifest.json").read_text())
    cert = signer(apk, tools)
    require(not expected or expected.replace(":", "").lower() == cert, "Unexpected release signer")
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    require(apk.name == f"andmx.{name}.APK" and data["apk"] == apk.name
            and data["versionName"] == name and data["versionCode"] == int(code)
            and data["packageName"] == "com.andmx" and data["sourceCommit"] == commit
            and data["sha256"] == digest and data["certificateSha256"] == cert, "Release manifest mismatch")
    sums = [f"{digest}  {apk.name}"]
    if "delta" in data:
        delta = data["delta"]
        patch = apk.parent / f"andmx.{name}.amx"
        require(delta["file"] == patch.name and delta["bytes"] == patch.stat().st_size
                and delta["targetBytes"] == apk.stat().st_size and delta["sha256"] == hashlib.sha256(patch.read_bytes()).hexdigest(),
                "Delta metadata mismatch")
        sums.append(f"{delta['sha256']}  {patch.name}")
    require((apk.parent / "SHA256SUMS").read_text().splitlines() == sums, "Checksum list mismatch")
    if tag:
        published_signer = (ROOT / "release/certificate.sha256").read_text().strip()
        require(cert == published_signer, "Signer differs from the published APK")
        require(data["workingTreeDirty"] is False
                and not subprocess.check_output(["git", "status", "--porcelain"], cwd=ROOT), "Expected clean signed release")
        tagged = subprocess.check_output(["git", "rev-parse", f"refs/tags/{tag}^{{commit}}"], cwd=ROOT, text=True)
        require(tagged.strip() == commit, "Release tag points to a different commit")


def check_upgrade(serial, previous, candidate, tools):
    old, new = versions()[-2:]
    metadata = subprocess.check_output([tools / "aapt", "dump", "badging", previous], text=True)
    require(metadata.startswith(f"package: name='com.andmx' versionCode='{old[1]}' versionName='{old[0]}'"),
            "Wrong previous APK")
    require(signer(previous, tools) == signer(candidate, tools), "APK signers differ")

    def adb(*command):
        return subprocess.check_output(["adb", "-s", serial, *command], text=True, timeout=120).strip()

    require(adb("shell", "getprop", "ro.product.cpu.abi") == "arm64-v8a", "ARM64 required")
    require("package:com.andmx" not in adb("shell", "pm", "list", "packages", "com.andmx").splitlines(),
            "Use a dedicated device without AndMX installed")
    first_install = None
    for path, version, flags in [(previous, old, []), (candidate, new, ["-r"])]:
        require("Success" in adb("install", *flags, str(path)), f"Failed to install {version[0]}")
        info = adb("shell", "dumpsys", "package", "com.andmx")
        require(f"versionName={version[0]}" in info and f"versionCode={version[1]} " in info, "Installed version mismatch")
        installed = re.search(r"firstInstallTime=(.+)", info)[1]
        require(first_install in (None, installed), "Install time changed during upgrade")
        first_install = installed
        launch = adb("shell", "am", "start", "-W", "-n", "com.andmx/.ui2.MainActivity2")
        require("Status: ok" in launch, launch)
        time.sleep(3)
        require(adb("shell", "pidof", "com.andmx"), "App exited after launch")
    print(f"Installed and launched {old[0]} → {new[0]} on {adb('shell', 'getconf', 'PAGE_SIZE')}-byte pages")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", nargs=2)
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--build-tools", type=Path)
    parser.add_argument("--signed", action="store_true")
    parser.add_argument("--certificate")
    parser.add_argument("--tag")
    parser.add_argument("--upgrade-from", type=Path)
    parser.add_argument("--serial")
    args = parser.parse_args()
    name, code = versions()[-1]
    require(not args.version or args.version == [name, code], f"Expected {name} {code}")
    require(not args.tag or args.tag == "v" + name, "Tag/version mismatch")
    require(bool(args.upgrade_from) == bool(args.serial), "Supply --upgrade-from and --serial together")
    require(not (args.tag or args.certificate or args.upgrade_from) or args.signed, "Tag and signer checks require --signed")
    require(not args.signed or args.apk, "Missing signed APK")
    print(f"AndMX {name} ({code})")
    if args.apk:
        require(args.build_tools, "Specify --build-tools")
        digest = verify_apk(args.apk, args.build_tools, name, code)
        if args.signed:
            verify_manifest(args.apk, args.build_tools, name, code, digest, args.certificate, args.tag)
            if args.upgrade_from:
                check_upgrade(args.serial, args.upgrade_from, args.apk, args.build_tools)
        print(f"ARM64 APK • {args.apk.stat().st_size:,} bytes • SHA-256 {digest}")


if __name__ == "__main__":
    main()
