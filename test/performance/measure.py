"""Run two or three snapshots in forward and reverse order (see README)."""
import os
from pathlib import Path
import subprocess
import sys
from zipfile import ZipFile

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
plugin_import = args[:1] == ["--plugin-import"]
if plugin_import:
    args = ["^bench[.]ImportBenchmark[.]importerMiss64$", *args[1:]]
footprint = args == ["--footprint"]


def engine_path(revision):
    source = revision.removesuffix("+cache-import-misses")
    options = ["-Dnashorn.args=--cache-import-misses"] if source != revision else []
    # Only historical snapshots had a second artifact.
    if source == "working-java8":
        raise ValueError("Use working for the unified engine on all JDKs")
    java8 = source.endswith("-java8")
    source = source.removesuffix("-java8")
    snapshot = root if source == "working" else work / source
    engine = snapshot / "build/nashorn"
    jar = engine / ("java8/dist/nashorn-java8.jar" if java8 else "dist/nashorn.jar")
    if not jar.is_file():
        raise FileNotFoundError(jar)
    return snapshot, engine, jar, options


artifacts = {revision: engine_path(revision) for revision in revisions}
if footprint:
    print("run,revision,version,scripts,heap_bytes,metaspace_bytes")
else:
    # Historical snapshots can only participate in the common benchmark set.
    exclude = None
    for _, _, jar, _ in artifacts.values():
        with ZipFile(jar) as archive:
            if "org/openjdk/nashorn/internal/runtime/linker/JavaExtensions.class" not in archive.namelist():
                exclude = "^bench[.]ExtensionBenchmark[.]"
                break
            if b"registerExtension" not in archive.read("org/openjdk/nashorn/internal/objects/NativeJava.class"):
                exclude = "^bench[.]ExtensionBenchmark[.]scriptExtension"
    if exclude:
        args.extend(["-e", exclude])
for index, revision in enumerate(revisions + revisions[::-1], 1):
    snapshot, engine, jar, options = artifacts[revision]
    properties = (snapshot / "make/nashorn/project.properties").read_text(encoding="utf-8")
    version = next(line.split("=")[1] for line in properties.splitlines() if line.startswith("nashorn.version="))
    paths = [work / "harness/classes", work / "harness/dependency/*"]
    if plugin_import:
        options = [*options, "-Dimport.plugin.jar=" + str(jar)]
    else:
        paths.append(jar)
    paths.append(engine / "dependencies/9.11.1/*")
    cp = os.pathsep.join(map(str, paths))
    if footprint:
        result = subprocess.check_output([java, *options, "-Xms512m", "-Xmx512m", "-XX:+UseG1GC",
                                          "-cp", cp, "bench.CompiledFootprint"], text=True)
        if not result.startswith(version + ","):
            raise ValueError(result)
        print(index, revision, result.strip(), sep=",", flush=True)
        continue
    output = output_dir / f"{index}-{revision}"
    print(output, flush=True)
    with output.with_suffix(".log").open("w") as log:
        subprocess.run([java, "-Dengine.version=" + version, *options, "-cp", cp, "org.openjdk.jmh.Main",
                        "-foe", "true", "-prof", "gc", "-rf", "json", "-rff", output.with_suffix(".json"),
                        *args], stdout=log, stderr=subprocess.STDOUT, check=True)
