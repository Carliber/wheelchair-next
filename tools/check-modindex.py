#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Check doc/mod-analysis/README.md table rows link to the right report file.

A row is OK when the linked file name's normalized form equals the normalized
modid, or name, or jar stem of that row's mod. Flags mismatches and orphans.
Known false positive: Loot++ links to lootplusplus.md but its mcmod.info modid
is the untouched 'examplemod' template shared with DenseNeutronCollectors.
"""
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
META = json.load(open(os.path.join(ROOT, "modpack-test/modmeta/_all.json")))


def norm(s):
    return re.sub(r"[^a-z0-9]", "", s.lower())


# build lookup: normalized key candidates -> (display name, modid, jar)
cand = {}
for m in META:
    keys = set()
    if m.get("modid"):
        keys.add(norm(m["modid"]))
    if m.get("name"):
        keys.add(norm(m["name"]))
    keys.add(norm(re.sub(r"[^A-Za-z0-9._-]+", "_", m["jar"][:-4])))
    for k in keys:
        if len(k) >= 4:
            cand[k] = (m.get("name") or m["jar"], m.get("modid") or "-", m["jar"])

have = set(f[:-3] for f in os.listdir(os.path.join(ROOT, "doc/mod-analysis")) if f.endswith(".md")) - {"README"}
readme = open(os.path.join(ROOT, "doc/mod-analysis/README.md")).read()
used = []
bad = []
for line in readme.splitlines():
    mrow = re.match(r"\| (.+?) \| `?([^`|]+)`? \| \[([a-z0-9_-]+)\]\(\3\.md\) \|", line)
    if not mrow:
        continue
    disp, mid, target = mrow.group(1), mrow.group(2).strip(), mrow.group(3)
    used.append(target)
    want = {norm(mid)} if mid != "-" else set()
    want |= {norm(disp)}
    tn = norm(target)
    if not (want & {tn}) and not (tn in cand and cand[tn][0] == disp):
        # allow jar-stem-only files (mcmod.info missing): link file must belong to *this* row
        ok = False
        for k in want:
            hit = cand.get(k)
            if hit and (norm(hit[0]) == tn or tn in k or k in tn and abs(len(k) - len(tn)) <= 3):
                ok = True
                break
        if not ok:
            bad.append((disp, mid, target))

dup = sorted(set(x for x in used if used.count(x) > 1))
orphans = sorted(have - set(used))
print("rows:", len(used), "| dups:", dup, "| orphans:", orphans)
for d, mid, t in bad:
    print("BAD:", d, "|", mid, "->", t)
sys.exit(1 if bad else 0)
