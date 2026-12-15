#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Extract per-mod hard evidence from modpack jars (read-only).

Usage: python3 -I tools/extract-modmeta.py <mods_dir> <out_dir>

Per jar outputs one JSON: mcmod.info fields, lang tile./item. counts+samples,
class-constant-pool keyword hits (recipe registration / energy / fluid APIs),
TileEntity class names, mixin configs. Evidence-only, no guessing.
"""
import json
import os
import re
import sys
import zipfile


KEYWORDS = {
    # vanilla recipe registration (constant-pool method refs)
    "kw_addRecipe": b"addRecipe",
    "kw_addShapeless": b"addShapelessRecipe",
    "kw_addSmelting": b"addSmelting",
    # IC2 machine recipes api (ic2.api.recipe.Recipes fields)
    "kw_ic2_api_recipe": b"ic2/api/recipe",
    "kw_ic2_api_energy": b"ic2/api/energy",
    "kw_ic2_api_crops": b"ic2/api/crops",
    # CoFH / forge energy
    "kw_cofh_energy": b"cofh/api/energy",
    # forge fluids
    "kw_fluid_api": b"net/minecraftforge/fluids",
    # AE2 api
    "kw_ae2_api": b"appeng/api",
    # botania api
    "kw_botania_api": b"vazkii/botania/api",
    # thaumcraft api
    "kw_tc_api": b"thaumcraft/api",
    # ore dict
    "kw_oredict": b"OreDictionary",
    # crafting manager direct
    "kw_craftingmgr": b"crafting/CraftingManager",
    # furnace smelting (TileEntityFurnace ref = has furnace-like TE)
    "kw_furnace_te": b"TileEntityFurnace",
    # world gen (chunk provider hook = generates into chunks)
    "kw_worldgen": b"IChunkProvider",
    # entity registration
    "kw_entityreg": b"EntityRegistry",
    # gui handler
    "kw_guihandler": b"IGuiHandler",
    # NPC/villager trade
    "kw_merchant": b"MerchantRecipe",
}

STR_RE = re.compile(rb"[ -~]{5,}")


def load_mcmod(zf):
    for cand in ("mcmod.info", "minecraftmodule.info"):
        try:
            raw = zf.read(cand)
        except KeyError:
            continue
        try:
            data = json.loads(raw.decode("utf-8", "replace"))
        except ValueError:
            # some packs ship trailing commas / plain text
            return {"_raw_head": raw[:300].decode("utf-8", "replace")}
        if isinstance(data, list):
            data = data[0] if data else {}
        return data if isinstance(data, dict) else {}
    return None


def load_langs(zf):
    langs = {}  # code -> {key: value}
    tile_keys, item_keys = [], []
    for name in zf.namelist():
        if "/lang/" not in name or not name.endswith((".lang", ".properties")):
            continue
        base = name.rsplit("/", 1)[-1]
        code = base.split(".")[0]
        try:
            raw = zf.read(name).decode("utf-8", "replace")
        except Exception:
            continue
        kv = {}
        for line in raw.splitlines():
            if "=" not in line or line.startswith("#"):
                continue
            k, v = line.split("=", 1)
            k, v = k.strip(), v.strip()
            if not k or not v:
                continue
            kv[k] = v
        if code in ("en_US", "en_us", "zh_CN", "zh_cn") and kv:
            langs.setdefault(code, {}).update(kv)
    return langs


def scan_classes(zf):
    hits = {k: 0 for k in KEYWORDS}
    tiles, guis = set(), set()
    n_cls = 0
    for name in zf.namelist():
        if not name.endswith(".class"):
            continue
        n_cls += 1
        try:
            raw = zf.read(name)
        except Exception:
            continue
        for k, pat in KEYWORDS.items():
            if pat in raw:
                hits[k] += 1
        if "net/minecraft/" in name:
            continue
        stem = name[:-6]
        last = stem.rsplit("/", 1)[-1]
        if ("Tile" in last or "TE" == last[:2]) and "$" not in last:
            tiles.add(stem.replace("/", "."))
    return hits, tiles, n_cls


def pick(d, *keys):
    for k in keys:
        if k in d and d[k]:
            return d[k]
    return None


def analyze(jar_path):
    out = {"jar": os.path.basename(jar_path)}
    try:
        zf = zipfile.ZipFile(jar_path)
    except zipfile.BadZipFile:
        out["error"] = "not a zip/jar"
        return out
    with zf:
        mi = load_mcmod(zf)
        if mi is not None:
            out["modid"] = pick(mi, "modid")
            out["name"] = pick(mi, "name")
            out["version"] = pick(mi, "version")
            out["authors"] = pick(mi, "authorList", "authors", "author")
            desc = pick(mi, "description")
            if desc:
                out["description"] = desc[:500]
            if "_raw_head" in mi:
                out["mcmod_raw_head"] = mi["_raw_head"]
        langs = load_langs(zf)
        en = langs.get("en_US") or langs.get("en_us") or {}
        zh = langs.get("zh_CN") or langs.get("zh_cn") or {}
        tiles = sorted(k[5:] for k in en if k.startswith("tile."))
        items = sorted(k[5:] for k in en if k.startswith("item."))
        out["n_tile"] = len(tiles)
        out["n_item"] = len(items)
        out["tiles_sample"] = tiles[:60]
        out["items_sample"] = items[:60]
        out["zh_sample"] = {k: v for k, v in list(zh.items())[:80] if "." in k}
        hits, tile_cls, n_cls = scan_classes(zf)
        out["n_class"] = n_cls
        out["kw"] = {k: v for k, v in hits.items() if v}
        out["tile_classes"] = sorted(tile_cls)[:80]
        mixins = [n for n in zf.namelist() if n.endswith(".json") and "mixin" in n.lower()]
        if mixins:
            out["mixin_json"] = mixins
    return out


def main():
    mods_dir, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    jars = sorted(
        f for f in os.listdir(mods_dir)
        if f.endswith(".jar") and not f.endswith("-sources.jar")
    )
    summary = []
    for i, j in enumerate(jars):
        info = analyze(os.path.join(mods_dir, j))
        stem = re.sub(r"[^A-Za-z0-9._-]+", "_", j[:-4])
        with open(os.path.join(out_dir, "%03d-%s.json" % (i, stem)), "w") as f:
            json.dump(info, f, ensure_ascii=False, indent=1)
        summary.append(info)
        print("%3d/%3d %-56s %s" % (i + 1, len(jars), j[:56], info.get("modid") or "?"))
    with open(os.path.join(out_dir, "_all.json"), "w") as f:
        json.dump(summary, f, ensure_ascii=False, indent=1)
    print("done:", len(summary), "->", out_dir)


if __name__ == "__main__":
    main()
