#!/usr/bin/env python3
"""Phase0 static scan: counts contract violations. No code execution of mod."""
import re, pathlib, collections, json, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent / "src/main/java"
RULES = [
 ("R1 empty-catch (silent failure)", r'catch\s*\([^)]*\)\s*\{\s*\}'),
 ("R1 broad catch Exception", r'catch \(Exception'),
 ("R2 static non-final field (shared mutable)", r'^\s*(public|private|protected)\s+static\s+(?!final\b)[\w<>, ?\[\].]+\s+\w+\s*[=;]'),
 ("R3 getDayTime (non-monotonic clock)", r'getDayTime'),
 ("R3 %24000 without floorMod", r'% ?24000'),
 ("R4 teleportTo (bypass navigation)", r'teleportTo\('),
 ("R4 navigation.moveTo direct (bypass arbiter)", r'getNavigation\(\)\s*\.\s*moveTo'),
 ("R5 competing vanilla goals", r'goalSelector\.addGoal|targetSelector\.addGoal'),
 ("R6 Depth.Phase refs (2nd authority)", r'Depth\.Phase'),
 ("R6 PrimaryState refs (authority)", r'PrimaryState'),
 ("R6 canDoNow call sites (gate usage)", r'canDoNow'),
 ("R7 start/stopSleeping direct", r'startSleeping|stopSleeping'),
 ("R8 return null (silent failure surface)", r'return null'),
]
# Phase 0.5 分類：violation 只准降、authority（權威接線指標）只准升。
AUTHORITY = {"R6 PrimaryState refs (authority)", "R6 canDoNow call sites (gate usage)"}
BASELINE = pathlib.Path(__file__).resolve().parent.parent / "docs/arch/baseline.json"

def scan():
    files = [f for f in ROOT.rglob("*.java") if "platform/test" not in str(f)]  # 測試夾具不算真行為違規
    counts, detail = {}, {}
    for name, pat in RULES:
        hits = []
        for f in files:
            text = f.read_text(errors='ignore')
            if 'navigation.moveTo' in name:  # 全文掃描，換行躲不掉
                for m in re.finditer(pat, text):
                    hits.append(f"{f.relative_to(ROOT)}:{text.count(chr(10), 0, m.start()) + 1}")
            else:
                for i, l in enumerate(text.splitlines(), 1):
                    if re.search(pat, l): hits.append(f"{f.relative_to(ROOT)}:{i}")
        counts[name] = len(hits)
        detail[name] = hits
    god = max((len(f.read_text(errors='ignore').splitlines()), str(f.relative_to(ROOT)))
              for f in files)
    counts["R10 god-class max LOC"] = god[0]
    total_loc = sum(len(f.read_text(errors='ignore').splitlines()) for f in files)
    return files, total_loc, counts, detail, god

def main():
    files, total_loc, counts, detail, god = scan()
    if "--write-baseline" in sys.argv:
        BASELINE.write_text(json.dumps(counts, ensure_ascii=False, indent=1) + "\n")
        print(f"baseline written: {BASELINE}")
        return 0
    if "--check" in sys.argv:
        base = json.loads(BASELINE.read_text())
        failed = False
        for name, count in counts.items():
            limit = base.get(name)
            if limit is None:
                print(f"NEW METRIC {name}: {count} (baseline 無此項，先分類再入棘輪)")
                failed = True
            elif name in AUTHORITY and count < limit:
                print(f"RATCHET FAIL {name}: {count} < baseline {limit}（權威接線只准升）")
                failed = True
            elif name not in AUTHORITY and count > limit:
                print(f"RATCHET FAIL {name}: {count} > baseline {limit}（違規只准降）")
                failed = True
            else:
                print(f"ok {name}: {count} (baseline {limit})")
        print("arch ratchet: " + ("FAIL" if failed else "PASS"))
        return 1 if failed else 0
    print(f"files={len(files)} loc={total_loc}")
    for name, _ in RULES:
        hits = detail[name]
        print(f"{name}: {len(hits)} in {len(set(h.rsplit(':',1)[0] for h in hits))} files")
        for h in hits: print(f"  {h}")
    print(f"LOC {god[0]} {god[1]}")
    return 0

if __name__ == "__main__":
    sys.exit(main())
