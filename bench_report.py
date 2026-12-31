"""Tính tỉ lệ bắt nhầm/bắt đúng từ benchmark.
sessions.csv: uuid,nhom,nhan(legit|cheat),phut
Dùng: python bench_report.py sessions.csv evidence.jsonl"""
import sys, csv, json, collections

flags = collections.defaultdict(list)
for line in open(sys.argv[2], encoding="utf-8"):
    e = json.loads(line)
    flags[e["uuid"]].append(e["check"])
groups = collections.defaultdict(list)
for uuid, group, label, minutes in csv.reader(open(sys.argv[1], encoding="utf-8")):
    groups[(group, label)].append((uuid, float(minutes)))
for (group, label), ss in sorted(groups.items()):
    hit = sum(1 for u, _ in ss if flags[u])
    total = sum(len(flags[u]) for u, _ in ss)
    hours = sum(t for _, t in ss) / 60
    checks = collections.Counter(c for u, _ in ss for c in flags[u])
    print(f"{group:14} {label:6} người={len(ss)} bị_cờ={hit} cờ/giờ={total / hours:.2f} {dict(checks)}")
