"""Export ABBA or ABCCBA to CSV, or regenerate the comparison from an existing CSV."""
import csv
import json
import sys
from collections import defaultdict
from pathlib import Path
from statistics import median


def export(path, upstream, modified, optimized=None):
    work = Path(__file__).resolve().parents[2] / "build/perf"
    revisions = [upstream, modified]
    if optimized:
        revisions.append(optimized)
        work /= "three-way"
    rows = []
    for run, revision in enumerate(revisions + revisions[::-1], 1):
        for case in json.loads((work / f"{run}-{revision}.json").read_text(encoding="utf-8")):
            name = case["benchmark"].split(".")[-1]
            time = case["primaryMetric"]
            allocation = case["secondaryMetrics"]["gc.alloc.rate.norm"]
            if time["scoreUnit"] != "ns/op" or allocation["scoreUnit"] != "B/op":
                raise ValueError("Unexpected units")
            for fork, samples in enumerate(zip(time["rawData"], allocation["rawData"], strict=True), 1):
                for iteration, (ns, size) in enumerate(zip(*samples, strict=True), 1):
                    rows.append((name, revision, run, fork, iteration, ns, size))
    with path.open("w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["case", "revision", "run", "fork", "iteration", "ns/op", "B/op"])
        writer.writerows(rows)


def compare(path):
    cases = defaultdict(lambda: defaultdict(list))
    with path.open(encoding="utf-8") as data:
        for row in csv.DictReader(data):
            cases[row["case"]][int(row["run"])].append((float(row["ns/op"]), float(row["B/op"])))
    count = max(max(runs) for runs in cases.values())
    if count == 6:
        print("| Case | A ns/op | B ns/op | C ns/op | C/A − 1 | C/B − 1 | A B/op | B B/op | C B/op |")
        print("|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    else:
        print("| Case | A ns/op | B ns/op | Time change | B2/A1 | B3/A4 | A B/op | B B/op |")
        print("|---|---:|---:|---:|---:|---:|---:|---:|")
    for name, runs in sorted(cases.items()):
        if count not in (4, 6) or set(runs) != set(range(1, count + 1)) or len(set(map(len, runs.values()))) != 1:
            raise ValueError(f"Incomplete comparison for {name}")
        a, b = runs[1] + runs[count], runs[2] + runs[count - 1]
        ta, ma = map(median, zip(*a))
        tb, mb = map(median, zip(*b))
        if count == 6:
            tc, mc = map(median, zip(*(runs[3] + runs[4])))
            print(f"| {name} | {ta:,.2f} | {tb:,.2f} | {tc:,.2f} | {tc/ta-1:+.1%} | "
                  f"{tc/tb-1:+.1%} | {ma:,.2f} | {mb:,.2f} | {mc:,.2f} |")
            continue
        t1, t2, t3, t4 = [median(t for t, _ in runs[i]) for i in range(1, 5)]
        print(f"| {name} | {ta:,.2f} | {tb:,.2f} | {tb/ta-1:+.1%} | {t2/t1-1:+.1%} | "
              f"{t3/t4-1:+.1%} | {ma:,.2f} | {mb:,.2f} |")


if __name__ == "__main__":
    csv_path = Path(sys.argv[1])
    if len(sys.argv) > 2:
        export(csv_path, *sys.argv[2:])
    compare(csv_path)
