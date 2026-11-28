#!/usr/bin/env python3
"""Convert decision_tree_compact.txt into the google-20250206 Lua model file.

One-off generator for the SPEC-v1.1 appendix; not part of the build.
"""
import re, sys

FEATURES = {
    "pre mean z": "PRE.meanZ",
    "post mean z": "POST.meanZ",
    "pre mean y": "PRE.meanY",
    "post mean y": "POST.meanY",
    "pre planar deviation q44": "PRE.Q44",
    "pre planar deviation q75": "PRE.Q75",
    "pre planar deviation q94": "PRE.Q94",
    "post planar deviation q44": "POST.Q44",
    "post planar deviation q75": "POST.Q75",
    "post planar deviation q94": "POST.Q94",
    "pre off-axis variance": "PRE.PCA2var",
    "post off-axis variance": "POST.PCA2var",
    "pre q94/q44 ratio": "PRE.qRatio94",
    "pre q75/q44 ratio": "PRE.qRatio75",
    "pre arc change": "PRE.arc",
    "post arc change": "POST.arc",
    "pre normalized range": "PRE.rangeNorm",
    "pre rms": "PRE.RMS",
    "post rms": "POST.RMS",
    "pre max jerk": "PRE.maxJerk",
    "post mean jerk": "POST.meanJerk",
    "peak magnitude bucket": "peakBucket",
    "peak max second derivative": "peakMaxSecondDeriv",
    "peak min second derivative": "peakMinSecondDeriv",
    "peak first derivative": "peakMaxFirstDeriv",
}

CLAUSE = re.compile(
    r"(?:^|,\s+(?:and\s+)?)"
    r"([A-Za-z0-9 /\-]+?)\s+is\s+"
    r"(more than\s+-?[\d.]+"
    r"|at most\s+-?[\d.]+"
    r"|between\s+-?[\d.]+\s+\(exclusive\)\s+and\s+-?[\d.]+)"
)

def key_for(phrase: str) -> str:
    p = phrase.strip().lower()
    if p not in FEATURES:
        raise SystemExit(f"unknown feature phrase: {p!r}")
    return FEATURES[p]

def cond_lua(phrase: str, rest: str) -> tuple[str, str]:
    k = key_for(phrase)
    m = re.fullmatch(r"more than (-?[\d.]+)", rest)
    if m:
        return k, f'f["{k}"] > {m.group(1)}'
    m = re.fullmatch(r"at most (-?[\d.]+)", rest)
    if m:
        return k, f'f["{k}"] <= {m.group(1)}'
    m = re.fullmatch(r"between (-?[\d.]+) \(exclusive\) and (-?[\d.]+)", rest)
    if m:
        return k, f'(f["{k}"] > {m.group(1)} and f["{k}"] <= {m.group(2)})'
    raise SystemExit(f"unknown comparator: {rest!r}")

def parse_rule(body: str):
    out = []
    for m in CLAUSE.finditer(body):
        phrase = m.group(1).strip()
        if phrase.startswith("and "):
            phrase = phrase[4:]
        out.append((phrase, m.group(2).strip()))
    return out

def main():
    src = open("decision_tree_compact.txt").read()
    blob = src.split("Accept if:", 1)[1].rsplit("Otherwise, reject.", 1)[0]
    raw = re.split(r";\s*or\b", blob)
    rules = []
    for r in raw:
        r = r.strip().strip(";.\n ").replace("\n", " ")
        if r.startswith("- "):
            r = r[2:]
        if r:
            rules.append(r)
    print(f"parsed {len(rules)} rules", file=sys.stderr)
    total = 0
    for i, r in enumerate(rules, 1):
        cl = parse_rule(r)
        total += len(cl)
    print(f"total clauses: {total}", file=sys.stderr)

    em = []  # emit lines
    em.append('slug = "google-20250206"')
    em.append('name = "Tree (Google Play)"')
    em.append("")
    em.append("-- No parameters. File format and feature keys: see SPEC-v1.1.md.")
    em.append("-- Verdict semantics: REJECT by default; ACCEPT iff any rule holds.")
    em.append("")
    em.append("function evaluate(f)")
    for i, r in enumerate(rules, 1):
        conds = []
        orig = []
        for phrase, rest in parse_rule(r):
            _, lua = cond_lua(phrase, rest)
            conds.append(lua)
            orig.append(f"{phrase} is {rest}")
        em.append(f"  -- rule {i}: {'; '.join(orig)}")
        em.append(f"  if {' and '.join(conds)} then return true end")
    em.append("  return false")
    em.append("end")
    open("google_20250206.lua", "w").write("\n".join(em) + "\n")
    print("wrote google_20250206.lua", file=sys.stderr)

if __name__ == "__main__":
    main()
