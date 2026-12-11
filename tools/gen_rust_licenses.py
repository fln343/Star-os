#!/usr/bin/env python3
"""Writes app/src/main/assets/licenses/Rust-libraries.txt: the license of every Rust library inside
the SteamVR bridge (native/alvr), for the About screen.

Run after changing native/alvr/Cargo.toml or Cargo.lock:
    python3 tools/gen_rust_licenses.py
It fails if a library's license is not one Star OS allows, or if its license file cannot be found.
"""
import json
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CRATE = os.path.join(ROOT, "native", "alvr")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "licenses", "Rust-libraries.txt")
TARGETS = ["aarch64-linux-android", "armv7-linux-androideabi", "x86_64-linux-android"]
# Permissive licenses only (owner rule 4). ISC, Zlib, 0BSD and Unicode-3.0 are permissive, notice-only
# licenses of the same kind as MIT/BSD.
ALLOWED = {"MIT", "Apache-2.0", "BSD-2-Clause", "BSD-3-Clause", "BSL-1.0", "CC0-1.0", "ISC", "Zlib", "0BSD",
           "Unicode-3.0", "Unlicense"}
LICENSE_FILE = re.compile(r"^(LICEN[CS]E|COPYING|NOTICE|UNLICENSE)([-_.].*)?$", re.I)
MIT_TEXT = """Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction, including
without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the
following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial
portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO
EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER
IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE
USE OR OTHER DEALINGS IN THE SOFTWARE."""


def license_files(d):
    """License files in the package, else in the repository it came from (git checkouts)."""
    while True:
        files = sorted(f for f in os.listdir(d) if LICENSE_FILE.match(f) and os.path.isfile(os.path.join(d, f)))
        if files:
            return d, files
        up = os.path.dirname(d)
        # Only git checkouts share license files from a parent folder; registry crates stand alone.
        if "/git/checkouts/" not in d or os.path.basename(os.path.dirname(up)) == "checkouts" or up == d:
            return d, []
        d = up


def standard_text(p, lic):
    """The package ships no license file: the standard text of the license it declares."""
    who = ", ".join(p.get("authors") or []) or f"the {p['name']} authors"
    alts = [a.strip("() ") for a in lic.replace("/", " OR ").split(" OR ")]
    note = "(no license file in the published package; standard text of its declared license)"
    if "MIT" in alts:
        return [("MIT " + note, f"MIT License\n\nCopyright (c) {who}\n\n{MIT_TEXT}")]
    if "Apache-2.0" in alts:
        return [("Apache-2.0 " + note, f"Copyright {who}.\nLicensed under the Apache License, Version 2.0 (full text below or above).")]
    if "CC0-1.0" in alts:
        return [("CC0-1.0 " + note, f"By {who}: dedicated to the public domain under Creative Commons CC0 1.0 Universal.")]
    return []


def run(*args):
    return subprocess.run(args, cwd=CRATE, check=True, capture_output=True, text=True).stdout


def ok(expr):
    """True when the SPDX expression can be satisfied with allowed licenses only."""
    e = expr.replace("/", " OR ")
    # Split on OR at the top level; AND parts must all be allowed.
    def alternatives(s):
        depth, cur, out = 0, "", []
        for tok in re.findall(r"\(|\)|[^\s()]+", s):
            if tok == "(":
                depth += 1
            elif tok == ")":
                depth -= 1
            if depth == 0 and tok == "OR":
                out.append(cur.strip()); cur = ""
            else:
                cur += " " + tok
        out.append(cur.strip())
        return out
    for alt in alternatives(e):
        a = alt.strip()
        if a.startswith("(") and a.endswith(")") and a.count("(") == 1:
            a = a[1:-1]
        parts = [p.strip("() ") for p in re.split(r"\bAND\b", a)]
        if all(ok(p) if " OR " in p else p in ALLOWED for p in parts):
            return True
    return False


def main():
    meta = json.loads(run("cargo", "metadata", "--format-version", "1", "--locked"))
    by_id = {p["id"]: p for p in meta["packages"]}
    used = set()
    for t in TARGETS:
        tree = run("cargo", "tree", "-e", "normal", "--target", t, "--prefix", "none", "-f", "{p}", "--locked")
        for line in tree.splitlines():
            m = re.match(r"^(\S+) v(\S+)", line)
            if m and m.group(1) != "star_alvr":
                used.add((m.group(1), m.group(2)))
    alvr_license = None
    entries, problems = [], []
    for p in sorted(by_id.values(), key=lambda p: (p["name"], p["version"])):
        if (p["name"], p["version"]) not in used:
            continue
        lic = p.get("license") or ""
        if not ok(lic):
            problems.append(f"{p['name']} {p['version']}: license '{lic}' is not allowed")
        d, files = license_files(os.path.dirname(p["manifest_path"]))
        texts = []
        for f in files:
            with open(os.path.join(d, f), encoding="utf-8", errors="replace") as fh:
                texts.append((f, fh.read().strip()))
        if not texts and p["name"].startswith("alvr_"):
            # ALVR's crates share the repository's LICENSE (MIT).
            if alvr_license is None:
                root = d
                while root != "/" and not os.path.exists(os.path.join(root, "LICENSE")):
                    root = os.path.dirname(root)
                with open(os.path.join(root, "LICENSE"), encoding="utf-8") as fh:
                    alvr_license = fh.read().strip()
            texts = [("LICENSE", alvr_license)]
        if not texts:
            texts = standard_text(p, lic)
        if not texts:
            problems.append(f"{p['name']} {p['version']}: no license file found in {d}")
        entries.append((p, lic, texts))
    if problems:
        sys.exit("\n".join(problems))
    out = ["SteamVR in Star OS uses ALVR (MIT) and these Rust libraries, each under its own license.",
           "Where a library offers a choice of licenses, Star OS uses it under the permissive ones.", ""]
    for p, lic, _ in entries:
        out.append(f"- {p['name']} {p['version']}: {lic}")
    seen = {}
    for p, lic, texts in entries:
        out += ["", "=" * 72, f"{p['name']} {p['version']} ({lic})", "=" * 72]
        for f, t in texts:
            # The full Apache-2.0 text is the same in every library: printed once, then referred to.
            if "Apache License" in t[:200] and "Version 2.0" in t[:400] and "TERMS AND CONDITIONS" in t:
                if "apache" in seen:
                    out += [f"[{f}: Apache License 2.0, full text above under {seen['apache']}]"]
                    continue
                seen["apache"] = p["name"]
            out += [f"--- {f} ---", t]
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as fh:
        fh.write("\n".join(out) + "\n")
    print(f"{len(entries)} libraries -> {os.path.relpath(OUT, ROOT)} ({os.path.getsize(OUT) // 1024} KB)")


if __name__ == "__main__":
    main()
