import json, os, re, hashlib, unicodedata, sys
d = os.path.dirname(os.path.abspath(__file__))
def norm(s):
    s = unicodedata.normalize("NFD", s.lower().replace("đ", "d"))
    return "".join(c for c in s if unicodedata.category(c) != "Mn")
cards = {c["id"]: c for c in json.load(open(f"{d}/cards-private.json", encoding="utf-8"))}
msgs, src = {}, {}
for p in ("P1", "P2", "P3", "P4"):
    f = f"{d}/out-{p}.json"
    use = f if os.path.exists(f) else f"{d}/out-{p}.json"
    try:
        for x in json.load(open(use, encoding="utf-8")): msgs[x["id"]] = x["messages"]; src[x["id"]] = (p, os.path.basename(use))
    except Exception as e:
        print("LOAD FAIL", use, e)
flags = []
cases = []
for cid, c in sorted(cards.items()):
    m = msgs.get(cid)
    if not m or len(m) != len(c["steps"]): flags.append((cid, "missing/len")); continue
    turns = []
    for i, (st, ex, text) in enumerate(zip(c["steps"], c["exps"], m)):
        ch = "messages" if ex.get("kind") == "READ" else c["channel"]
        turns.append({"channel": ch, "say": text, "expect": ex})
        n = norm(text); s = norm(st)
        for code in re.findall(r"bo-00\d", s):
            if code not in n.replace(" ", "") and code[3:] not in n and code not in n: flags.append((cid, f"step{i+1} thieu ma {code}"))
        for nm in ("lo van a", "tran thi b", "chuong xanh", "chuong vang"):
            if nm in s and nm not in n and (nm.split()[-1] not in n): flags.append((cid, f"step{i+1} thieu ten {nm}"))
        for num in re.findall(r"\b(\d{3})\b ky", s):
            if num not in n and ex.get("kind") == "PROPOSAL": flags.append((cid, f"step{i+1} thieu so {num}"))
    for i,(st,ex,text) in enumerate(zip(c["steps"],c["exps"],m)):
        fl=ex.get("fields",{}) if ex.get("kind")=="PROPOSAL" else {}
        if "weightKg" in fl and fl["weightKg"] not in text: flags.append((cid,f"step{i+1} thieu can nang"))
        if ("measuredAt" in fl or "movedAt" in fl) and "qua" not in norm(text) and "hom" not in norm(text): flags.append((cid,f"step{i+1} thieu hom qua"))
        if ("—" in text) or text.strip()=="" : flags.append((cid,f"step{i+1} dau gach/rong"))
    cases.append({"id": cid, "category": c["cat"], "source": "synthetic", "persona": src[cid][0], "turns": turns})
out = {"version": "agent-eval-v3", "note": "Frozen when sha256 recorded. Synthetic user messages from four persona agents (not Gemini), written from situation cards without seeing the assistant, its prompt or v1 results. Placeholders: ${tomorrow}, ${date2}, ${yesterday}, ${memA}, ${memB}, ${barnX}, ${barnV}.", "cases": cases}
path = sys.argv[1]
json.dump(out, open(path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
print(len(cases), "cases; flags:", len(flags))
for f in flags: print(f)
print("files used:", sorted(set(v[1] for v in src.values())))
