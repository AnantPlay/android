#!/bin/bash
# Synthetic test media for the emulator gate (see make_media.py for the film model).
# OUT must be the REPO ROOT's out/ — serve.py (started from the repo root) serves
# out/media, so a script-local out/ made every media request 404.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"
ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
case "${OUT:-}" in "") OUT="$ROOT/out" ;; /*) ;; *) OUT="$ROOT/$OUT" ;; esac
export OUT
command -v ffmpeg >/dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg; }
command -v espeak-ng >/dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg espeak-ng; }
python3 make_media.py

echo "== ffmpeg: main film HLS (360p + 720p) =="
FONT=/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf
[ -f "$FONT" ] || FONT=$(fc-match -f '%{file}' sans 2>/dev/null || echo "")
DT="drawtext=fontfile=${FONT}:text='%{pts\\:hms}':x=10:y=10:fontcolor=white:box=1:boxcolor=black@0.5"
ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=854x480:rate=24:duration=1200" \
  -f lavfi -i "testsrc2=size=1280x720:rate=24:duration=1200" \
  -i "$OUT/media/main_speech.wav" \
  -filter_complex "[0:v]scale=640:360,${DT}:fontsize=36[v0];[1:v]${DT}:fontsize=48[v1]" \
  -map "[v0]" -map 2:a -map "[v1]" -map 2:a \
  -c:v libx264 -preset veryfast -g 48 -c:a aac \
  -b:v:0 500k -b:v:1 1200k -b:a:0 64k -b:a:1 96k \
  -f hls -hls_time 4 -hls_list_size 0 -hls_segment_type mpegts \
  -master_pl_name master.m3u8 -var_stream_map "v:0,a:0,name:360p v:1,a:1,name:720p" \
  "$OUT/media/stream_%v.m3u8"

echo "== ffmpeg: music film mp4 =="
ffmpeg -y -loglevel error -f lavfi -i "testsrc2=size=640x360:rate=24:duration=360" \
  -i "$OUT/media/music_speech.wav" \
  -c:v libx264 -preset veryfast -b:v 500k -g 48 -c:a aac -shortest \
  "$OUT/media/music.mp4"

ls -la "$OUT/media" | grep -v line_ | tee "$OUT/media_ls.txt"
echo "MEDIA OK"
