#!/usr/bin/env bash
set -euo pipefail
mkdir -p libs classes main
for a in core discovery discovery-sdk extension-api math-algorithms search solver-ir validation; do
  if [[ ! -s "libs/$a.jar" ]]; then
    curl -fsSL "https://repo.maven.apache.org/maven2/io/github/carstenartur/regelsuche-$a/0.5.5/regelsuche-$a-0.5.5.jar" -o "libs/$a.jar"
  fi
done
sha256sum -c src/JARS.sha256
math="${1:?Pass the Regelsuche checkout containing the public equation and signal API}/regelsuche-math-algorithms/src/main/java/de/regelsuche/math/algorithms"
javac -cp 'libs/*' -d classes "$math"/scientific/SparseEquationSearch.java \
  "$math"/signals/{PeriodicStatistics,JointPower}.java src/{Profiles,Rules,TrackFit}.java
