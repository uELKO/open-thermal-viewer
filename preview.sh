#!/bin/bash
# Renders the UI on a PC into build/ui_*.png: ./preview.sh /path/Roboto.ttf [en|de]
set -euo pipefail
cd "$(dirname "$0")"; J=app/src/main/java/io/github/uelko/openthermalviewer; rm -rf build/ui; mkdir -p build/ui
javac -nowarn -encoding UTF-8 -d build/ui $(find tests/shim -name '*.java') $J/core/*.java \
  $J/{ThermalView,PanelView,GalleryView,IconButton}.java tests/java/UiPreview.java
java -Djava.awt.headless=true -Duser.language=${2:-en} -Duser.country=$([ "${2:-en}" = de ] && echo DE || echo US) -Dstdout.encoding=UTF-8 "-Dfont=$1" -cp build/ui UiPreview
