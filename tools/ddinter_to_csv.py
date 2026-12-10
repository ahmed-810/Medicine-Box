#!/usr/bin/env python3
"""
بيحوّل ملفات DDInter (CSV اللي بتنزّلها من الموقع) إلى assets/interactions.csv اللي التطبيق بيقراه.

الاستخدام:
    python3 tools/ddinter_to_csv.py <مجلد فيه ملفات DDInter> src/main/assets/interactions.csv

بيدوّر على أعمدة (من غير حساسية لحالة الحروف):
    اسم الدواء الأول : Drug_A | DrugA | Drug A | drug_a
    اسم الدواء التاني: Drug_B | DrugB | Drug B | drug_b
    الخطورة          : Level | Severity | Severity level
    (اختياري) الوصف  : Description | Mechanism | Note

البيانات من DDInter 2.0 ورخصتها CC BY-NC-SA 4.0 (استخدام غير تجاري، مع ذكر المصدر ومشاركة المشتقات بنفس الرخصة).
"""
import csv, glob, os, sys

A = ("drug_a", "druga", "drug a")
B = ("drug_b", "drugb", "drug b")
S = ("level", "severity", "severity level")
N = ("note", "description", "mechanism")

def pick(cols, names):
    for i, c in enumerate(cols):
        if c.strip().lower() in names:
            return i
    return -1

def main(src, out):
    files = sorted(glob.glob(os.path.join(src, "**", "*.csv"), recursive=True))
    if not files:
        print("no csv files in", src); return 1

    rows = {}
    for f in files:
        with open(f, encoding="utf-8-sig", newline="") as fh:
            rd = csv.reader(fh)
            header = next(rd, None)
            if not header:
                continue
            ia, ib, isv, inn = pick(header, A), pick(header, B), pick(header, S), pick(header, N)
            if ia < 0 or ib < 0:
                print("skip (no drug columns):", f); continue
            for r in rd:
                if len(r) <= max(ia, ib):
                    continue
                a, b = r[ia].strip(), r[ib].strip()
                if not a or not b:
                    continue
                sev = r[isv].strip() if isv >= 0 and len(r) > isv else ""
                note = r[inn].strip() if inn >= 0 and len(r) > inn else ""
                k = tuple(sorted((a.upper(), b.upper())))
                # لو الزوج اتكرر، نخلّي الأخطر
                rank = {"major": 3, "moderate": 2, "minor": 1}
                if k not in rows or rank.get(sev.lower(), 0) > rank.get(rows[k][0].lower(), 0):
                    rows[k] = (sev, note)

    os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
    with open(out, "w", encoding="utf-8", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["drug_a", "drug_b", "severity", "note"])
        for (a, b), (sev, note) in sorted(rows.items()):
            w.writerow([a, b, sev, note])
    print(f"wrote {len(rows)} pairs to {out}")
    return 0

if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(__doc__); sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
