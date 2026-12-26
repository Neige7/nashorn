"""Interleave compiled-script trials across revisions, or summarize a saved CSV."""
import csv
import json
import os
from pathlib import Path
from statistics import median
import subprocess
import sys
from collections import defaultdict


work = Path(__file__).resolve().parents[2] / "build/perf"
cases = {"evalCompiled": 1, "rotateContexts": 1, "sharedScript": 4}


def command(rev):
    java = Path(os.environ["JAVA_HOME"]) / "bin/java"
    snapshot = work / rev
    props = (snapshot / "make/nashorn/project.properties").read_text(encoding="utf-8")
    version = next(s.split("=")[1] for s in props.splitlines() if s.startswith("nashorn.version="))
    engine = snapshot / "build/nashorn"
    cp = os.pathsep.join(map(str, [work / "harness/classes", work / "harness/dependency/*",
                                  engine / "dist/nashorn.jar", engine / "dependencies/9.11.1/*"]))
    return [java, "-Dengine.version=" + version, "-cp", cp]


def measure(path, revisions):
    folder = work / path.stem
    folder.mkdir(exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["case", "revision", "round", "iteration", "ns/op", "B/op"])
        for rnd in range(6):
            shift = (rnd // 2) * len(revisions) // 3
            order = revisions[shift:] + revisions[:shift]
            for rev in (order[::-1] if rnd % 2 else order):
                base = folder / f"{rnd + 1}-{rev}"
                print(base, flush=True)
                with base.with_suffix(".log").open("w") as log:
                    subprocess.run([*command(rev), "org.openjdk.jmh.Main",
                                    "-foe", "true", "-prof", "gc", "-rf", "json", "-rff", base.with_suffix(".json"),
                                    "-wi", "8", "-w", "600ms", "-i", "6", "-r", "400ms", "-f", "1",
                                    ".*(evalCompiled|rotateContexts|sharedScript)$"],
                                   stdout=log, stderr=subprocess.STDOUT, check=True)
                for result in json.loads(base.with_suffix(".json").read_text(encoding="utf-8")):
                    name = result["benchmark"].split(".")[-1]
                    time = result["primaryMetric"]
                    alloc = result["secondaryMetrics"]["gc.alloc.rate.norm"]
                    if result["threads"] != cases[name] or time["scoreUnit"] != "ns/op" or alloc["scoreUnit"] != "B/op":
                        raise ValueError(result["benchmark"])
                    samples = zip(time["rawData"][0], alloc["rawData"][0], strict=True)
                    for iteration, (ns, size) in enumerate(samples, 1):
                        writer.writerow([name, rev, rnd + 1, iteration, ns, size])
                out.flush()


def summarize(path):
    data = defaultdict(lambda: defaultdict(list))
    with path.open(encoding="utf-8") as source:
        for row in csv.DictReader(source):
            data[row["case"], row["revision"]][int(row["round"])].append((float(row["ns/op"]), float(row["B/op"])))
    print("case revision ns/op B/op | ns/op by JVM")
    for name in cases:
        for rev in dict.fromkeys(rev for _, rev in data):
            rounds = data[name, rev]
            if set(rounds) != set(range(1, 7)) or any(len(rows) != 6 for rows in rounds.values()):
                raise ValueError(f"Incomplete trials for {name} {rev}")
            times, sizes = zip(*(tuple(map(median, zip(*rows))) for rows in rounds.values()))
            print(name, rev, f"{median(times):.2f} {median(sizes):.2f} |", *(f"{t:.2f}" for t in times))


if __name__ == "__main__":
    target = Path(sys.argv[1])
    if sys.argv[2:]:
        measure(target, sys.argv[2:])
    summarize(target)
