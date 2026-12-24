#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
TOOLCHAIN="${TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="${JAVA_HOME:-$TOOLCHAIN/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
rm -rf build/test-classes
mkdir -p build/test-classes
javac -encoding UTF-8 -source 8 -target 8 -d build/test-classes \
  src/com/davi/naofacabarulho/Logic.java \
  src/com/davi/naofacabarulho/House.java \
  src/com/davi/naofacabarulho/NetPlay.java \
  src/com/davi/naofacabarulho/MenuNav.java \
  src/com/davi/naofacabarulho/MenuLayout.java \
  test/CoreTests.java test/NetTests.java
java -Dfile.encoding=UTF-8 -cp build/test-classes CoreTests
java -Dfile.encoding=UTF-8 -cp build/test-classes NetTests
