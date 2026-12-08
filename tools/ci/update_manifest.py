#!/usr/bin/env python3
"""Writes update.json for one build: what the app's "Check for updates" reads (see core/.../update/Updates.kt).

usage: update_manifest.py --channel alpha|beta --tag TAG --version V --build N --commit SHA --dir DIST > update.json
The directory must hold exactly one .apk and one .msi.
"""
import argparse, glob, hashlib, json, os, re, sys

ap = argparse.ArgumentParser()
for a in ("channel", "tag", "version", "build", "commit", "dir"):
    ap.add_argument("--" + a, required=True)
args = ap.parse_args()

if args.channel not in ("alpha", "beta"):
    sys.exit(f"unknown channel {args.channel}")
if args.channel == "alpha" and args.tag != "alpha":
    sys.exit("alpha builds use the tag 'alpha'")
if args.channel == "beta" and not re.fullmatch(r"v\d+\.\d+\.\d+", args.tag):
    sys.exit(f"beta tag {args.tag} is not vX.Y.Z")

def one(ext, platform):
    found = sorted(glob.glob(os.path.join(args.dir, "*" + ext)))
    if len(found) != 1:
        sys.exit(f"expected exactly one {ext} in {args.dir}, found {found}")
    path = found[0]
    name = os.path.basename(path)
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", name):
        sys.exit(f"file name {name} is not a plain name")
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return {"platform": platform, "name": name, "sha256": h.hexdigest(), "size": os.path.getsize(path)}

manifest = {
    "schema": 1,
    "channel": args.channel,
    "tag": args.tag,
    "version": args.version,
    "build": int(args.build),
    "commit": args.commit,
    "files": [one(".apk", "android"), one(".msi", "windows")],
}
json.dump(manifest, sys.stdout, indent=2)
print()
