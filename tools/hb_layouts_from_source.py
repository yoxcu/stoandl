#!/usr/bin/env python3
"""Derive every released native_heartbeat_record layout from a PebbleOS checkout.

Why this exists
---------------
`HeartbeatLayout.kt` mirrors PebbleOS `analytics.def`: one metric table (declaration order, each
metric tagged with the first release that emits it) plus one row per released `(size, version)`
layout. When a firmware release changes `analytics.def`, this script prints what to add, straight
from the source, instead of an offset hunt:

    python3 tools/hb_layouts_from_source.py ~/src/PebbleOS             # layouts + metric table
    python3 tools/hb_layouts_from_source.py ~/src/PebbleOS --kotlin    # the same, as Kotlin lines
    python3 tools/hb_layouts_from_source.py ~/src/PebbleOS --offsets v4.33.0   # one release's map
    python3 tools/hb_layouts_from_source.py ~/src/PebbleOS --ref origin/main   # + an untagged revision

`--ref <rev>` adds one revision that no release tag names (e.g. `origin/main`) as a pseudo-release
after every tag, so a layout change is seen before it ships: it prints `UNRELEASED <size> B / v<ver>
at <rev>` and, with `--kotlin`, the lines to add, marked UNRELEASED. Add them only once the first
release tag contains the change, with that tag as `since`/`fw`; the revision itself gets no row.
`--offsets <rev>` works for it too.

It reads only git objects (`git show <tag>:<path>`, `git grep <tag>`), so the checkout's working tree
does not matter. Releases are the `vX.Y.Z[.W]` tags that carry an `analytics.def`. The record struct
(`struct … native_heartbeat_record {`) is found by content, not by path: it moved from
`fw/services/analytics/native.c` to `subsys/analytics/native.c` and, in v4.48.0, to
`subsys/analytics/analytics.c` (with `HEARTBEAT_RECORD_VERSION`, formerly `NATIVE_…`). A tag after the
first one with a record that has an `analytics.def` but no struct or version define is reported as
`UNREADABLE <tag>` on stderr and the script exits 1: the tree moved again, and a tag left out of the
size table would leave its layout undecoded without a word. The record is
`version:u8 | timestamp:u64 | build_id:u8[20]` (29 B) followed by the metrics in declaration order,
packed: UNSIGNED/SIGNED/TIMER = 4 B, SCALED_* = 4 B + u16 scale, STRING(len) = len + 1.

Packed only from v4.10.0 on. Before that (v4.9.158 … v4.9.184) native.c wrote
`__attribute__((packed)) struct native_heartbeat_record`, an attribute GCC ignores in that position, so
those records have natural ARM alignment (timestamp @8, padding after every u16 scale) and none of the
layouts this computes. PebbleOS fac6968e moved the attribute (`struct PACKED …`). Such releases are
skipped and listed as UNPACKED on stderr; their records are not decoded.

A `(size, version)` pair that two releases fill with different metric lists is reported as a
COLLISION: such a pair cannot be decoded safely and must not get a row.
"""
import re, subprocess, sys

HEADER = 1 + 8 + 20
KINDS = {"UNSIGNED": "U32", "SIGNED": "I32", "TIMER": "TIMER",
         "SCALED_UNSIGNED": "SCALED_U32", "SCALED_SIGNED": "SCALED_I32", "STRING": "STR"}


def git(repo, *args):
    return subprocess.run(["git", "-C", repo, *args], capture_output=True, text=True, check=True).stdout


def semver(tag):
    return tuple(int(x) for x in tag.lstrip("v").split("."))


def size_of(kind, strlen):
    return 6 if kind.startswith("SCALED") else strlen + 1 if kind == "STR" else 4


def record_source(repo, tag, paths):
    """The C file that declares the record struct at a tag, or None. Found by content, since the
    firmware tree moves it: fw/services/analytics/native.c, then subsys/analytics/native.c, and from
    v4.48.0 subsys/analytics/analytics.c. Unit tests (tests/) carry their own copies and are skipped."""
    found = subprocess.run(["git", "-C", repo, "grep", "-l", "native_heartbeat_record {", tag, "--", "*.c", ":!tests"],
                           capture_output=True, text=True).stdout.split()
    found = [f.split(":", 1)[1] for f in found]
    found = found or [p for p in paths if p.endswith("analytics/native.c")]  # the older path list
    return found[0] if found else None


def layout_at(repo, tag):
    """(version, [(name, kind, strlen)], packed) at a tag, or None when it has no analytics.def.
    version is None when the tag has an analytics.def but no record struct or version define."""
    paths = git(repo, "ls-tree", "-r", "--name-only", tag).splitlines()
    defs = [p for p in paths if p.endswith("analytics/analytics.def")]
    if not defs:
        return None
    metrics = []
    for m in re.finditer(r"^\s*PBL_ANALYTICS_METRIC_DEFINE_(\w+)\(([^)]*)\)", git(repo, "show", f"{tag}:{defs[0]}"), re.M):
        args = [a.strip() for a in m.group(2).split(",")]
        kind = KINDS[m.group(1)]
        metrics.append((args[0], kind, int(args[1]) if kind == "STR" else 0))
    src = record_source(repo, tag, paths)
    if src is None:
        return None, metrics, False
    native = git(repo, "show", f"{tag}:{src}")
    v = re.search(r"#define\s+(?:NATIVE_)?HEARTBEAT_RECORD_VERSION\s+(\d+)", native)
    return (int(v.group(1)) if v else None), metrics, is_packed(native)


def is_packed(native_c):
    """Whether the record struct is really packed: the attribute must sit between `struct` and the tag
    (`struct PACKED native_heartbeat_record`); GCC ignores it in front of `struct`."""
    return re.search(r"struct\s+(PACKED|PBL_PACKED|__attribute__\s*\(\(\s*packed\s*\)\))\s+native_heartbeat_record\b",
                     native_c) is not None


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    repo = sys.argv[1]
    tags = sorted((t for t in git(repo, "tag").split() if re.fullmatch(r"v\d+(\.\d+)+", t)), key=semver)
    ref = sys.argv[sys.argv.index("--ref") + 1] if "--ref" in sys.argv else None
    if ref is not None:
        git(repo, "rev-parse", "--verify", f"{ref}^{{commit}}")  # fails loudly on a typo
        tags.append(ref)  # the pseudo-release sorts after every tag

    def order_key(t):
        return (float("inf"),) if t == ref else semver(t)
    releases = []  # (tag, version, metrics, size)
    unpacked = []
    seen_struct = False
    for t in tags:
        got = layout_at(repo, t)
        if got and got[0] is None and seen_struct:
            # A tag after the first one with a record has analytics.def but no struct or version: the
            # tree moved again, and a silent skip would leave the newest layout out of the table.
            print(f"UNREADABLE {t}: record struct not found (firmware tree moved?)", file=sys.stderr)
            return 1
        if got and got[0] is not None:
            seen_struct = True
            version, metrics, packed = got
            if not packed:
                unpacked.append(t)
                continue
            releases.append((t, version, metrics, HEADER + sum(size_of(k, n) for _, k, n in metrics)))
    if unpacked:
        print(f"UNPACKED (natural alignment, skipped): {unpacked[0]} … {unpacked[-1]} ({len(unpacked)} tags)",
              file=sys.stderr)

    if "--offsets" in sys.argv:
        want = sys.argv[sys.argv.index("--offsets") + 1]
        for t, version, metrics, size in releases:
            if t == want:
                o = HEADER
                for name, kind, n in metrics:
                    print(f"{o:4d}  {name}  {kind}")
                    o += size_of(kind, n)
                print(f"{o:4d}  (end: {size} B / v{version})")
                return 0
        print(f"{want}: no such release with a heartbeat record", file=sys.stderr)
        return 1

    # One row per (size, version), keyed to the first release that emitted it.
    layouts, collisions = {}, []
    for t, version, metrics, size in releases:
        names = [m[0] for m in metrics]
        prev = layouts.get((size, version))
        if prev is None:
            layouts[(size, version)] = (t, names)
        elif prev[1] != names:
            collisions.append(f"{size} B / v{version}: {prev[0]} and {t} differ")

    # The superset in declaration order: each release's new metrics go right after their predecessor.
    order, kinds, since, until = [], {}, {}, {}
    for t, _, metrics, _ in releases:
        names = [m[0] for m in metrics]
        for i, (name, kind, n) in enumerate(metrics):
            if name in kinds and kinds[name] != (kind, n):
                collisions.append(f"{name} changes type at {t}: {kinds[name]} -> {(kind, n)}")
            kinds.setdefault(name, (kind, n))
            if name not in since:
                since[name] = t
                at = order.index(names[i - 1]) + 1 if i > 0 else 0
                order.insert(at, name)
        for name in order:
            if name not in names and name not in until and order_key(t) > order_key(since[name]):
                until[name] = t
    base = releases[0][0]
    mark = "  // UNRELEASED: no row until a release tag has it"

    if "--kotlin" in sys.argv:
        for name in order:
            kind, n = kinds[name]
            args = [f'"{name}"', kind] + ([f"strLen = {n}"] if kind == "STR" else [])
            if since[name] != base:
                args.append(f'since = "{since[name].lstrip("v")}"')
            if name in until:
                args.append(f'until = "{until[name].lstrip("v")}"')
            unreleased = ref is not None and ref in (since[name], until.get(name))
            print(f"        M({', '.join(args)}),{mark if unreleased else ''}")
        print()
        for (size, version), (t, names) in layouts.items():
            print(f'        Layout(size = {size}, version = {version}, fw = "{t.lstrip("v")}"),  // {len(names)} metrics'
                  + (mark.replace("  //", ",") if t == ref else ""))
    else:
        print("size     ver  first release  metrics")
        for (size, version), (t, names) in layouts.items():
            print(f"{size:4d} B  v{version}   {t:<13}  {len(names)}")
        print(f"\n{len(order)} metrics in declaration order (since = first release, until = first without):")
        for i, name in enumerate(order, 1):
            kind, n = kinds[name]
            span = f"{since[name]}" + (f" .. {until[name]}" if name in until else "")
            print(f"{i:3d}  {name:<48} {kind + (f'[{n + 1}]' if kind == 'STR' else ''):<12} {span}")
    if ref is not None:
        got = next(((v, m, size) for t, v, m, size in releases if t == ref), None)
        if got is None:
            print(f"{ref}: no packed heartbeat record", file=sys.stderr)
        else:
            version, metrics, size = got
            first, names = layouts[(size, version)]
            if first == ref:
                print(f"\nUNRELEASED {size} B / v{version} at {ref} ({len(metrics)} metrics): "
                      f"add its row only from the first tag that has it")
            elif names == [m[0] for m in metrics]:
                print(f"\n{ref}: same {size} B / v{version} layout as {first}, nothing to add")
            # else: a COLLISION with a release, reported below
    for c in collisions:
        print(f"COLLISION: {c}", file=sys.stderr)
    return 1 if collisions else 0


if __name__ == "__main__":
    sys.exit(main())
