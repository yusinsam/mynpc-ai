#!/usr/bin/env python3
"""Phase0 static scan: counts contract violations. No code execution of mod."""
import re, pathlib, collections
ROOT = pathlib.Path(__file__).resolve().parent.parent / "src/main/java"
RULES = [
 ("R1 empty-catch (silent failure)", r'catch\s*\([^)]*\)\s*\{\s*\}'),
 ("R1 broad catch Exception", r'catch \(Exception'),
 ("R2 static non-final field (shared mutable)", r'^\s*(public|private|protected)\s+static\s+(?!final\b)[\w<>, ?\[\].]+\s+\w+\s*[=;]'),
 ("R3 getDayTime (non-monotonic clock)", r'getDayTime'),
 ("R3 %24000 without floorMod", r'% ?24000'),
 ("R4 teleportTo (bypass navigation)", r'teleportTo\('),
 ("R4 navigation.moveTo direct (bypass arbiter)", r'getNavigation\(\)\.moveTo'),
 ("R5 competing vanilla goals", r'goalSelector\.addGoal|targetSelector\.addGoal'),
 ("R6 Depth.Phase refs (2nd authority)", r'Depth\.Phase'),
 ("R6 PrimaryState refs (authority)", r'PrimaryState'),
 ("R6 canDoNow call sites (gate usage)", r'canDoNow'),
 ("R7 start/stopSleeping direct", r'startSleeping|stopSleeping'),
 ("R8 return null (silent failure surface)", r'return null'),
]
files = list(ROOT.rglob("*.java"))
total_loc = sum(len(f.read_text(errors='ignore').splitlines()) for f in files)
print(f"files={len(files)} loc={total_loc}")
for name, pat in RULES:
    hits = []
    for f in files:
        for i, l in enumerate(f.read_text(errors='ignore').splitlines(), 1):
            if re.search(pat, l): hits.append(f"{f.relative_to(ROOT)}:{i}")
    print(f"{name}: {len(hits)} in {len(set(h.rsplit(':',1)[0] for h in hits))} files")
    for h in hits: print(f"  {h}")
# god class
for f in sorted(files, key=lambda p: -len(p.read_text(errors='ignore').splitlines()))[:5]:
    print(f"LOC {len(f.read_text(errors='ignore').splitlines())} {f.relative_to(ROOT)}")
