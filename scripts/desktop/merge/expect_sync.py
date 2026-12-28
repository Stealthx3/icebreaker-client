#!/usr/bin/env python3
"""
Reconciles expect classes with their Android actuals after an upstream merge.

For each member an expect class declares: restores a lost `actual` on the Android member, moves
default values to the expect, and where upstream changed the signature carries the new one to the
expect and the desktop actual (its body stays). `@file` adds members upstream introduced,
one `Class.member = body` line each, with `body` the desktop implementation; write
`Class.member: Type = body` where Android infers the type. Members gone from Android are only reported.

usage: python3 -I scripts/desktop/merge/expect_sync.py [--apply] [@file]
"""
import re
import sys
from pathlib import Path

C, A, D = (Path(f"shared/src/{s}/kotlin") for s in ("commonMain", "androidMain", "desktopMain"))
MODS = r"(?:(?:public|actual|override|open|suspend|inline|operator|internal|lateinit|const|private|protected)\s+)*"
MEMBER = re.compile(r"^ {4}((?:@\w+(?:\([^)\n]*\))?\s+)*)(" + MODS + r")((?:fun|val|var)\s+(?:<[^>]+>\s+)?(?:[\w.<>?, ]+\.)?`?(\w+)`?)", re.M)
CLASS = re.compile(r"^((?:@[\w.]+(?:\([^)\n]*\))?\s+)*)((?:expect |actual |internal |data |sealed |abstract |open |final )*)(class|object|interface) (\w+)", re.M)


def sig_end(t, i):
    p = 0
    while i < len(t):
        c = t[i]
        if c in "(<[":
            p += 1
        elif c in ")]" or (c == ">" and t[i - 1] != "-"):
            p -= 1
        elif p == 0 and c in "={":
            break
        elif p == 0 and (c == "\n" or re.match(r"\s(?:get\(\)|by\b)", t[i:i + 7])):
            break
        i += 1
    while t[i - 1] == " ":
        i -= 1
    return i


def body_range(t, cls):
    for m in CLASS.finditer(t):
        if m.group(4) != cls:
            continue
        i, p = m.end(), 0
        while i < len(t):
            c = t[i]
            if c == "(":
                p += 1
            elif c == ")":
                p -= 1
            elif p == 0 and c == "{":
                e = re.compile(r"^\}", re.M).search(t, i)
                return i + 1, e.start()
            elif p == 0 and c == "\n" and not re.match(r"\s*[:){]", t[i:]):
                return None
            i += 1
    return None


def members(t, cls):
    r = body_range(t, cls)
    out = {}
    if r:
        for m in MEMBER.finditer(t, r[0], r[1]):
            e = sig_end(t, m.end())
            out.setdefault(m.group(4), []).append((m.start(2), e, m.group(2), t[m.start(3):e]))
    return out


def strip_defaults(s):
    out, i, p = [], 0, 0
    while i < len(s):
        c = s[i]
        if c in "(<[{":
            p += 1
        elif c in ")]}" or (c == ">" and s[i - 1] != "-"):
            p -= 1
        if c == "=" and p >= 1 and s[i + 1] != "=" and s[i - 1] not in "=!<>":
            q = p
            while i < len(s):
                d = s[i]
                if d in "([{":
                    q += 1
                elif d in ")]}":
                    q -= 1
                    if q < p:
                        break
                elif d == "," and q == p:
                    break
                i += 1
            tail = "\n" if "\n" in s[:i].rsplit(")", 1)[-1] and re.match(r"\s*\)", s[i - 1:i + 1]) else ""
            while out and out[-1] == " ":
                out.pop()
            continue
        out.append(c)
        i += 1
    return re.sub(r"[ \t]+\n", "\n", "".join(out))


def norm(s):
    s = strip_defaults(s)
    s = re.sub(r"\b(?:[a-z_]\w*\.)+(?=[A-Z])", "", s)
    s = re.sub(r",\s*\)", ")", s)
    s = re.sub(r"\bPlatform(?=[A-Z])|Type\b", "", s)
    return re.sub(r"\s+", "", s)


def imports(t):
    return {re.split(r"[. ]", m.group(0))[-1]: m.group(0) for m in re.finditer(r"^import .*$", t, re.M)}


def with_imports(t, sig, src):
    have = imports(t)
    pkg = re.search(r"^package .*$", t, re.M)
    add = []
    for n in set(re.findall(r"(?<![\w.])([A-Z]\w*)", strip_defaults(sig))) | set(re.findall(r"(?<![\w.])([A-Z]\w*)\.", sig)):
        if n not in have and n in src:
            add.append(src[n])
    return t if not add else t[:pkg.end()] + "\n\n" + "\n".join(sorted(add)) + t[pkg.end():].replace("\n\n", "\n", 1)


def find(root, rel, cls):
    d = root / rel.parent
    pat = re.compile(r"\bactual (?:\w+ )*(?:class|object|interface) " + cls + r"\b|^(?:@\w+\s+)*(?:class|object) " + cls + r"\b", re.M)
    for f in ([*d.glob("*.kt")] if d.exists() else []):
        if pat.search(f.read_text(encoding="utf-8")):
            return f
    return None


apply = "--apply" in sys.argv
adds, types = {}, {}
for a in sys.argv[1:]:
    if a.startswith("@"):
        for line in Path(a[1:]).read_text().splitlines():
            if line.strip():
                k, b = line.split(" = ", 1)
                cls, member = k.strip().split(".", 1)
                name, _, kind = member.partition(": ")
                adds[(cls, name)] = b.strip()
                if kind:
                    types[(cls, name)] = kind

for f in sorted(C.rglob("*.kt")):
    text = f.read_text(encoding="utf-8")
    for cm in re.finditer(r"^(?:@\w+\s+)*expect (?:\w+ )*(?:class|object) (\w+)", text, re.M):
        cls = cm.group(1)
        rel = f.relative_to(C)
        af, df = find(A, rel, cls), find(D, rel, cls)
        if not af or not df:
            continue
        names = list(members(f.read_text(encoding="utf-8"), cls))
        names += [m for (c, m) in adds if c == cls and m not in names]
        for n in names:
            e, a, d = (p.read_text(encoding="utf-8") for p in (f, af, df))
            em, am, dm = members(e, cls).get(n, []), members(a, cls).get(n, []), members(d, cls).get(n, [])
            am = [x for x in am if "private" not in x[2]]
            if not am:
                print(f"GONE {cls}.{n}")
                continue
            if len(am) > 1 or len(em) > 1:
                if any("actual" not in x[2] for x in am):
                    print(f"OVERLOADS {cls}.{n}")
                continue
            s, end, mods, sig = am[0]
            new = not em
            untyped = re.match(r"va[lr]\b", sig) and ":" not in sig
            changed = new or (not untyped and norm(sig) != norm(em[0][3]))
            bare = strip_defaults(sig)
            mark = "actual" not in mods
            if not (changed or mark or bare != sig):
                continue
            if changed:
                print(f"{'ADD' if new else 'CHANGE'} {cls}.{n}: {'' if new else re.sub(chr(10)+' *', ' ', em[0][3]) + '  ->  '}{re.sub(chr(10)+' *', ' ', sig)}")
                if not new and dm:
                    print("     desktop:", d[dm[0][1]:dm[0][1] + 90].split("\n")[0])
            elif mark:
                print(f"MARK {cls}.{n}")
            if not apply:
                continue
            af.write_text(a[:s] + ("actual " if mark else "") + mods + bare + a[end:], encoding="utf-8")
            if not changed:
                continue
            keep = " ".join(x for x in mods.split() if x in ("suspend", "override", "operator"))
            keep = keep + " " if keep else ""
            if untyped and (cls, n) in types:
                sig = bare = f"{sig}: {types[(cls, n)]}"
            elif untyped:
                print(f"     UNTYPED {cls}.{n}")
                continue
            src = imports(a)
            if new:
                i = body_range(e, cls)[1]
                e2 = e[:i].rstrip() + "\n\n    " + keep + sig + "\n" + e[i:]
            else:
                e2 = e[:em[0][0]] + keep + sig + e[em[0][1]:]
            f.write_text(with_imports(e2, sig, src), encoding="utf-8")
            if new:
                i = body_range(d, cls)[1]
                d2 = d[:i].rstrip() + "\n\n    actual " + keep + bare + " " + adds[(cls, n)] + "\n" + d[i:]
            elif dm:
                d2 = d[:dm[0][0]] + "actual " + keep + bare + d[dm[0][1]:]
            else:
                print(f"     NO DESKTOP {cls}.{n}")
                continue
            df.write_text(with_imports(d2, sig, src), encoding="utf-8")
