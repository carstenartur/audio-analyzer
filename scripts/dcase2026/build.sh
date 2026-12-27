#!/usr/bin/env bash
set -euo pipefail
mkdir -p libs classes main
for a in core discovery discovery-sdk extension-api math-algorithms search solver-ir validation; do
  if [[ ! -s "libs/$a.jar" ]]; then
    curl -fsSL "https://repo.maven.apache.org/maven2/io/github/carstenartur/regelsuche-$a/0.5.5/regelsuche-$a-0.5.5.jar" -o "libs/$a.jar"
  fi
done
sha256sum -c src/JARS.sha256
javac -cp 'libs/*' -d classes src/Rules.java
