#!/bin/bash
# Renders both trailers from the game itself. Usage: TRAILER_WORK=/some/empty/dir tools/trailer/make.sh [preview]
# Needs JDK 17, EGL (Mesa llvmpipe is enough), ffmpeg, node with playwright + chromium, python3 with numpy, scipy, numba, pillow.
# The final quality takes several hours on four cores without a GPU; "preview" a few minutes.
set -e
cd "$(dirname "$0")/../.."; R=$PWD; T=$R/tools/trailer; W=${TRAILER_WORK:?set TRAILER_WORK}; export TRAILER_WORK=$W
mkdir -p "$W"/{shots,snd,hud,titles_l,titles_v}
if [ "$1" = preview ]; then EVERY=4 SUB=1 OPEN=1 DIV=2 CRF=20; else EVERY=1 SUB=24 OPEN=12 DIV=1 CRF=15; fi
CP=$(./gradlew -q :desktop:classes :desktop:printCp | tail -1); export EGL_PLATFORM=surfaceless
SRC=desktop/src/main/kotlin/com/endlessdrive/desktop/TrailerShots.kt
names() { grep -o 'Trailer.Shot("[^"]*"' $SRC | cut -d'"' -f2 | grep -v '^icon$' | grep $1 '^v_'; }
shoot() { for n in $3; do java -Dw=$1 -Dh=$2 -Dq=2 -Dmsaa=0 -cp "$CP" com.endlessdrive.desktop.ShotsKt trailer "$W/shots" $n $EVERY $SUB $OPEN; done; }
shoot $((1920/DIV)) $((1080/DIV)) "$(names -v)" & a=$!
shoot $((1080/DIV)) $((1920/DIV)) "$(names -e)" & b=$!
wait $a; wait $b
java -cp "$CP" com.endlessdrive.desktop.ShotsKt trailersound "$W/snd"
TRAILER_HUD="$W/hud" ./gradlew -q :app:testDebugUnitTest --tests '*FilmHudTest.trailer*'
cd "$T"; python3 plan.py
for v in landscape:titles_l upright:titles_v; do
  n=${v%:*}; t=$W/${v#*:}
  node titles.js "$W/$n.json" "$t" $EVERY
  python3 score.py "$W/snd/score_$n.wav" $n; python3 mix.py $n "$W/$n.wav"
  python3 comp.py $n "$W/shots" "$t" "$W/$n.pic.mp4" $EVERY $CRF
  ffmpeg -y -loglevel error -i "$W/$n.pic.mp4" -i "$W/$n.wav" -c:v copy -c:a aac -b:a 256k -movflags +faststart "$W/$n.mp4"
done
