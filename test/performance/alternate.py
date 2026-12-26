"""Run three independent JVMs one batch at a time to limit clock-time drift."""
from collections import defaultdict
from contextlib import ExitStack
import csv
from itertools import permutations
from statistics import median
import subprocess
import sys
from compiled import command


def run(threads, rnd, writer):
    versions = ["386bda08", "3ed9bc64", "caa0fef5"]
    orders = list(permutations(versions))
    with ExitStack() as stack:
        workers = {}
        for rev in orders[rnd]:
            worker = stack.enter_context(subprocess.Popen(
                [*command(rev), "-Xms512m", "-Xmx512m", "-XX:+UseG1GC", "bench.EvalWorker", str(threads)],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True))
            if worker.stdout.readline().strip() != "ready":
                raise RuntimeError(rev)
            workers[rev] = worker
        for batch in range(54):
            for rev in orders[(batch + rnd) % 6]:
                worker = workers[rev]
                worker.stdin.write("run\n")
                worker.stdin.flush()
                ns, size = map(float, worker.stdout.readline().split(","))
                if batch >= 36:
                    writer.writerow([threads, rnd + 1, batch - 35, rev, ns, size])


def summarize(path):
    groups = defaultdict(lambda: defaultdict(list))
    with open(path, encoding="utf-8") as source:
        for row in csv.DictReader(source):
            groups[row["threads"], row["revision"]][row["round"]].append(
                (float(row["ns/step"]), float(row["B/op"])))
    if len(groups) != 6:
        raise ValueError("Expected three versions at two thread counts")
    print("threads revision ns/step B/op | ns/step by JVM")
    for (threads, rev), rounds in groups.items():
        if len(rounds) != 6 or any(len(rows) != 18 for rows in rounds.values()):
            raise ValueError(f"Incomplete batches for {threads} {rev}")
        times, sizes = zip(*(tuple(map(median, zip(*rows))) for rows in rounds.values()))
        print(threads, rev, f"{median(times):.2f} {median(sizes):.2f} |", *(f"{t:.2f}" for t in times))


if __name__ == "__main__":
    if sys.argv[1] == "--summary":
        summarize(sys.argv[2])
        sys.exit()
    with open(sys.argv[1], "w", newline="", encoding="utf-8") as dest:
        writer = csv.writer(dest, lineterminator="\n")
        writer.writerow(["threads", "round", "batch", "revision", "ns/step", "B/op"])
        for rnd in range(6):
            for threads in (1, 4):
                run(threads, rnd, writer)
                dest.flush()
                print("completed", rnd + 1, threads, flush=True)
    summarize(sys.argv[1])
