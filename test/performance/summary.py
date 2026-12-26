"""Export the ABBA run to CSV, or regenerate the comparison from an existing CSV."""
import csv
import json
import sys
from collections import defaultdict
from pathlib import Path
from statistics import median


def export(path, upstream, modified):
    work = Path(__file__).resolve().parents[2] / "build/perf"
    rows = []
    for run, revision in enumerate((upstream, modified, modified, upstream), 1):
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
    print("| Case | A ns/op | B ns/op | Time change | B2/A1 | B3/A4 | A B/op | B B/op |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|")
    for name, runs in sorted(cases.items()):
        if set(runs) != {1, 2, 3, 4} or len(set(map(len, runs.values()))) != 1:
            raise ValueError(f"Incomplete comparison for {name}")
        a, b = runs[1] + runs[4], runs[2] + runs[3]
        ta, ma = map(median, zip(*a))
        tb, mb = map(median, zip(*b))
        t1, t2, t3, t4 = [median(t for t, _ in runs[i]) for i in range(1, 5)]
        print(f"| {name} | {ta:,.2f} | {tb:,.2f} | {tb/ta-1:+.1%} | {t2/t1-1:+.1%} | "
              f"{t3/t4-1:+.1%} | {ma:,.2f} | {mb:,.2f} |")


if __name__ == "__main__":
    csv_path = Path(sys.argv[1])
    if len(sys.argv) > 2:
        export(csv_path, *sys.argv[2:])
    compare(csv_path)
