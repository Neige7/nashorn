#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${JAVA_HOME:?Set JAVA_HOME to JDK 21}"
mkdir -p build/perf
for rev in "$@"; do
    # 只接受提交哈希，避免分支移动或复用旧编译结果。
    [[ "$rev" =~ ^[0-9a-f]{8,40}$ ]] && git rev-parse --verify "${rev}^{commit}" || exit 1
    dir="build/perf/$rev"
    mkdir "$dir"
    git archive "$rev" make src test/nashorn/lib LICENSE ADDITIONAL_LICENSE_INFO | tar -xf - -C "$dir"
    ant -f "$dir/make/nashorn/build.xml" jar > "$dir/ant.log" 2>&1 || {
        tail -n 20 "$dir/ant.log"
        exit 1
    }
done
mvn -B -ntp -f test/performance/pom.xml compile \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=runtime
