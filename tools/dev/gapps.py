#!/usr/bin/env python3
"""Put Google Play and Google services into a PocketDroid system image.

    python3 tools/dev/gapps.py [--all] <gapps.zip | folder> [image-dir]

The package is an Android 11 (API 30) arm64 GApps package, for example OpenGApps
pico or MindTheGapps 11 arm64. Its files are copied into the image as system
apps, with the permissions, sysconfig, framework jars and native libraries that
come with them. Nothing is downloaded and no Google APK is kept in this repo:
the package is yours, the image it goes into is a local build.

Layouts understood:
  * a folder or zip with system/app, system/priv-app, system/etc, ... (MindTheGapps)
  * a folder or zip with app/, priv-app/, etc/, framework/, lib64/ at the top
  * OpenGApps: Core/*.tar.lz and GApps/*.tar.lz inside the zip (needs `lzip` or
    python-lzma's lzip support through the `lzip` command; without it, unpack
    the .tar.lz files first and pass the folder)
"""
import os
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

PARTS = ("system", "product", "system_ext", "vendor")
KEEP = ("app", "priv-app", "etc/permissions", "etc/sysconfig", "etc/default-permissions",
        "framework", "lib", "lib64", "etc/preferred-apps", "etc/security")
# A setup wizard would take the home screen's place; the rest of pico is wanted.
SKIP = ("setupwizard",)
# By default only what Play and Google services need; --all takes the whole package.
CORE = ("prebuiltgmscore", "phonesky", "googleservicesframework", "partnersetup", "googlecalendarsyncadapter",
        "googlecontactssyncadapter", "googlefeedback", "configupdater", "googleloginservice",
        "googlepackageinstaller", "googleonetimeinitializer", "googlebackuptransport", "gmscore", "vending")
ALL = False


def split(rel):
    parts = [x for x in rel.split("/") if x not in ("", ".")]
    # MindTheGapps: system/product/... and system/system_ext/... are the product and system_ext partitions
    if len(parts) > 1 and parts[0] == "system" and parts[1] in PARTS[1:]:
        parts = parts[1:]
    part = parts[0] if parts and parts[0] in PARTS else "system"
    if parts and parts[0] in PARTS:
        parts = parts[1:]
    return part, parts


def wanted(rel):
    low = rel.lower()
    if any(s in low for s in SKIP):
        return False
    _part, parts = split(rel)
    head = "/".join(parts[:2]) if parts[:1] == ["etc"] else (parts[0] if parts else "")
    if head not in KEEP:
        return False
    if not ALL and head in ("app", "priv-app"):
        return len(parts) > 1 and any(c in parts[1].lower() for c in CORE)
    return True


def place(src, rel, image):
    part, parts = split(rel)
    if not parts:
        return None
    to = os.path.join(image, part, *parts)
    os.makedirs(os.path.dirname(to), exist_ok=True)
    shutil.copyfile(src, to)
    return to


def from_folder(root, image):
    done = []
    for base, _dirs, files in os.walk(root):
        for name in files:
            src = os.path.join(base, name)
            rel = os.path.relpath(src, root).replace(os.sep, "/")
            if wanted(rel):
                to = place(src, rel, image)
                if to:
                    done.append(to)
    return done


def from_zip(path, image):
    done = []
    with zipfile.ZipFile(path) as z:
        names = z.namelist()
        tars = [n for n in names if n.endswith((".tar.lz", ".tar.xz", ".tar.gz", ".tgz"))]
        if tars:
            with tempfile.TemporaryDirectory() as tmp:
                for n in tars:
                    if not wanted(n) and "/Core/" not in n and "/GApps/" not in n and not n.startswith(("Core/", "GApps/")):
                        continue
                    raw = os.path.join(tmp, os.path.basename(n))
                    with z.open(n) as f, open(raw, "wb") as o:
                        shutil.copyfileobj(f, o)
                    done += from_tar(raw, image)
            return done
        for n in names:
            if n.endswith("/") or not wanted(n):
                continue
            with tempfile.NamedTemporaryFile(delete=False) as t:
                with z.open(n) as f:
                    shutil.copyfileobj(f, t)
                tmp = t.name
            try:
                to = place(tmp, n, image)
                if to:
                    done.append(to)
            finally:
                os.unlink(tmp)
    return done


def from_tar(path, image):
    done = []
    if path.endswith(".tar.lz"):
        if not shutil.which("lzip"):
            raise SystemExit(f"{path}: OpenGApps .tar.lz needs the `lzip` command to unpack; install it or unpack the package first")
        raw = path[:-3]
        with open(raw, "wb") as o:
            subprocess.run(["lzip", "-dc", path], stdout=o, check=True)
        path = raw
    with tarfile.open(path) as t:
        for m in t.getmembers():
            if not m.isfile() or not wanted(m.name):
                continue
            f = t.extractfile(m)
            if f is None:
                continue
            with tempfile.NamedTemporaryFile(delete=False) as tmp:
                shutil.copyfileobj(f, tmp)
                name = tmp.name
            try:
                to = place(name, m.name, image)
                if to:
                    done.append(to)
            finally:
                os.unlink(name)
    return done


def main(argv):
    if len(argv) < 2 or argv[1] in ("-h", "--help"):
        print(__doc__)
        return 0 if len(argv) > 1 else 2
    global ALL
    args = [a for a in argv[1:] if a != "--all"]
    ALL = len(args) != len(argv[1:])
    src = args[0]
    image = args[1] if len(args) > 1 else "image"
    if not os.path.isdir(os.path.join(image, "system")):
        raise SystemExit(f"{image}: no system image there (run tools/dev/siapkan.sh first)")
    if os.path.isdir(src):
        done = from_folder(src, image)
    elif src.endswith(".zip"):
        done = from_zip(src, image)
    elif src.endswith((".tar.lz", ".tar.xz", ".tar.gz", ".tgz", ".tar")):
        done = from_tar(src, image)
    else:
        raise SystemExit(f"{src}: a GApps .zip or a folder with system/ in it, please")
    apks = [d for d in done if d.endswith(".apk")]
    print(f"{len(done)} files into {image}, {len(apks)} APKs:")
    for a in sorted(apks):
        print(" ", os.path.relpath(a, image), f"{os.path.getsize(a) // 1024} KiB")
    core = ("PrebuiltGmsCore", "Phonesky", "GoogleServicesFramework", "com.google.android.gms", "com.android.vending", "com.google.android.gsf")
    if not any(any(c in a for c in core) for a in apks):
        print("warning: no Play services / Play Store APK was in that package; is it the arm64 Android 11 one?")
    print("Now start PocketDroid; Play and Google services register as system apps on first boot.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
