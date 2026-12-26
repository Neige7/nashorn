"""Run two or three snapshots in forward and reverse order (see README)."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
work = root / "build/perf"
java = Path(os.environ["JAVA_HOME"]) / "bin/java"
revisions = sys.argv[1:3]
args = sys.argv[3:]
output_dir = work
if args[:1] == ["--third"]:
    revisions.append(args[1])
    args = args[2:]
    output_dir = work / "three-way"
    output_dir.mkdir(exist_ok=True)
footprint = args == ["--footprint"]
if footprint:
    print("run,revision,version,scripts,heap_bytes,metaspace_bytes")
for index, revision in enumerate(revisions + revisions[::-1], 1):
    snapshot = root if revision == "working" else work / revision
    engine = snapshot / "build/nashorn"
    properties = (snapshot / "make/nashorn/project.properties").read_text(encoding="utf-8")
    version = next(line.split("=")[1] for line in properties.splitlines() if line.startswith("nashorn.version="))
    cp = os.pathsep.join(map(str, [work / "harness/classes", work / "harness/dependency/*",
                                  engine / "dist/nashorn.jar", engine / "dependencies/9.11.1/*"]))
    if footprint:
        result = subprocess.check_output([java, "-Xms512m", "-Xmx512m", "-XX:+UseG1GC",
                                          "-cp", cp, "bench.CompiledFootprint"], text=True)
        if not result.startswith(version + ","):
            raise ValueError(result)
        print(index, revision, result.strip(), sep=",", flush=True)
        continue
    output = output_dir / f"{index}-{revision}"
    print(output, flush=True)
    with output.with_suffix(".log").open("w") as log:
        subprocess.run([java, "-Dengine.version=" + version, "-cp", cp, "org.openjdk.jmh.Main",
                        "-foe", "true", "-prof", "gc", "-rf", "json", "-rff", output.with_suffix(".json"),
                        *args], stdout=log, stderr=subprocess.STDOUT, check=True)
