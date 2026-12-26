#!/bin/bash
# Core tests (needs a JDK only, no Android)
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p build/test
javac -nowarn -encoding UTF-8 -d build/test app/src/main/java/io/github/uelko/openthermalviewer/core/*.java tests/java/CoreTest.java
java -cp build/test CoreTest
