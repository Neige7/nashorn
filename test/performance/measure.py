"""Run after compiling the two snapshots and the shared JMH harness (see README)."""
import os
from pathlib import Path
import subprocess
import sys

root = Path(__file__).resolve().parents[2]
work = root / "build/perf"
java = Path(os.environ["JAVA_HOME"]) / "bin/java"
upstream, modified = sys.argv[1:3]
footprint = sys.argv[3:] == ["--footprint"]
if footprint:
    print("run,revision,version,scripts,heap_bytes,metaspace_bytes")
for index, revision in enumerate((upstream, modified, modified, upstream), 1):
    snapshot = work / revision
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
    output = work / f"{index}-{revision}"
    print(output, flush=True)
    with output.with_suffix(".log").open("w") as log:
        subprocess.run([java, "-Dengine.version=" + version, "-cp", cp, "org.openjdk.jmh.Main",
                        "-foe", "true", "-prof", "gc", "-rf", "json", "-rff", output.with_suffix(".json"),
                        *sys.argv[3:]], stdout=log, stderr=subprocess.STDOUT, check=True)
