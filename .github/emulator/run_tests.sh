#!/bin/bash
# In-emulator acceptance gate. Requires: provisioned device (provision.sh), media (make_media.sh),
# serve.py running on the runner, adb reverse 8765 already set.
#   Pass A  piecewise playback, measurement: apply timeline + subtitle samples
#   Pass B  seek / pause / rotate / landscape persistence / quality switch
#   S3      wrong-movie subtitle file: must never be confirmed or applied
#   S4      music over a cut: no sync applies while music plays
set -uo pipefail
# This script cd's to its own directory (for ui.py), so OUT and APK_DIR must be made
# absolute against the repo root — relative "out"/"pr-apks" silently resolved under
# .github/emulator/ and the install glob never matched (app never installed).
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"
ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
case "${OUT:-}" in "") OUT="$ROOT/out" ;; /*) ;; *) OUT="$ROOT/$OUT" ;; esac
export OUT
case "${APK_DIR:-}" in "") APK_DIR="$ROOT/pr-apks" ;; /*) ;; *) APK_DIR="$ROOT/$APK_DIR" ;; esac
mkdir -p "$OUT"
ADB=adb
PKG=me.champdev.weblock
BASE=http://10.0.2.2:8099
PASS=(); FAIL=()
check() { if [ "$2" = 0 ]; then PASS+=("$1"); echo "PASS  $1"; else FAIL+=("$1"); echo "FAIL  $1"; fi; }

# uiautomator dump can block forever on some images: hard-timeouts + retries, breadcrumb on failure
dump()  {
  timeout 30 $ADB shell uiautomator dump /sdcard/d.xml >/dev/null 2>&1 ||
    timeout 30 $ADB shell uiautomator dump /dev/tty > "$OUT/$1.xml" 2>/dev/null ||
    timeout 30 $ADB shell uiautomator dump /sdcard/d.xml >/dev/null 2>&1 ||
    echo "$(date +%H:%M:%S) DUMP-FAILED $1" >> "$OUT/test_breadcrumb.txt"
  $ADB pull /sdcard/d.xml "$OUT/$1.xml" >/dev/null 2>&1 || true
}
shot()  { timeout 30 $ADB shell screencap -p /sdcard/s.png >/dev/null 2>&1 || true; $ADB pull /sdcard/s.png "$OUT/$1.png" >/dev/null 2>&1 || true; }
mark()  { echo "$(date +%H:%M:%S) $*" >> "$OUT/test_breadcrumb.txt"; }
hastext() { python3 ui.py has "$OUT/$1.xml" "$2" >/dev/null 2>&1; }
taptext() { local xy; xy=$(python3 ui.py tap "$OUT/$2.xml" "$1") || return 1; $ADB shell input tap $xy; }

SIZE=$(timeout 20 $ADB shell wm size | tr -d '\r' | grep -o '[0-9]*x[0-9]*' | tail -1)
SW=${SIZE%x*}; SH=${SIZE#*x}
up_scroll() { $ADB shell input swipe $((SW/2)) $((SH*3/4)) $((SW/2)) $((SH/4)) 300; }

find_and_tap() { # text, dumpname
  local t="$1" d="$2"
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    dump "$d"
    if hastext "$d" "$t"; then taptext "$t" "$d" && return 0; fi
    up_scroll
  done
  echo "  could not find/tap: $t"
  return 1
}

status_pos() { curl -s -m 5 http://127.0.0.1:8765/status | python3 -c "import json,sys;print(json.load(sys.stdin).get('pos',0))" 2>/dev/null || echo -1; }
status_playing() { curl -s -m 5 http://127.0.0.1:8765/status | python3 -c "import json,sys;import sys as s;s.exit(0 if json.load(sys.stdin).get('playing') else 1)" 2>/dev/null; }

cast_play() { # body-file, tag -> posts the cast; answers the Ask dialog if it appears.
  # Returns 0 when the POST to the app's /play succeeded. Sets CAST_ASKED=1 when the
  # first-cast Ask dialog was on screen (only the FIRST cast from a new source asks;
  # later casts from the same source are already accepted and show no dialog).
  local f="$1" tag="$2"
  CAST_ASKED=0
  curl -s -m 120 -X POST --data @"$f" http://127.0.0.1:8765/play > "$OUT/cast_$tag.json" &
  local cpid=$!
  for _ in $(seq 1 60); do
    if ! kill -0 $cpid 2>/dev/null; then break; fi     # no dialog: already trusted, POST returned
    dump "ask_$tag"
    if hastext "ask_$tag" "Cast from"; then CAST_ASKED=1; break; fi
    sleep 0.5
  done
  if [ "$CAST_ASKED" = 1 ]; then
    shot "ask_$tag"
    taptext "Play" "ask_$tag" || true
  fi
  wait $cpid
  echo "  cast $tag: $(cat "$OUT/cast_$tag.json") asked=$CAST_ASKED"
  [ -s "$OUT/cast_$tag.json" ]
}

wait_playing() {
  for _ in $(seq 1 90); do
    status_playing && return 0
    sleep 1
  done
  echo "  never reached playing state"
  return 1
}

wait_pos() { # seconds [max-attempts, default 300]
  local want=$(( $1 * 1000 ))
  local max="${2:-300}"
  for _ in $(seq 1 "$max"); do
    local p; p=$(status_pos)
    [ "$p" -ge "$want" ] 2>/dev/null && return 0
    sleep 1
  done
  echo "  never reached pos $1s (at $(status_pos) ms)"
  return 1
}

# Full logcat (no tag filter): the -s SubSync variant came back empty for two sections
# while later ones filled — a full stream cannot miss and assert greps for the lines it needs.
start_logcat() { $ADB logcat -c; $ADB logcat -v threadtime > "$OUT/logcat_$1.txt" 2>&1 & LC_PID=$!; }
# Reveal the custom control bar. MENU (82) maps to rowFocus(true) -> showControls() whether or
# not the row is up, and the SECOND press lands with focus already on a chip, so inRow() is true
# and hideAt becomes now+8 s instead of the 3.5 s a first show gets — the uiautomator dump then
# fits inside the window. A tap must NOT be used: root's click listener toggles the bar off again.
wake() { $ADB shell input keyevent 82 >/dev/null 2>&1; sleep 1; $ADB shell input keyevent 82 >/dev/null 2>&1; sleep 1; }
start_poll()   { python3 poll_status.py "$OUT/status_$1.csv" > /dev/null 2>&1 & POLL_PID=$!; }
stop_bg()      { kill $LC_PID $POLL_PID 2>/dev/null; wait $LC_PID $POLL_PID 2>/dev/null; true; }

sample_subs() { # tag, times... -> subs_TAG.csv = actual_pos_seconds,shown_line
  local tag="$1"; shift
  for t in "$@"; do
    wait_pos "$t" 60 || true    # bounded hard: 23 samples x 300 s outran the whole step once
    local pos; pos=$(status_pos)
    dump "${tag}_t${t}"; shot "${tag}_t${t}"
    local s; s=$(python3 ui.py sub "$OUT/${tag}_t${t}.xml")
    echo "$(date +%s%3N),$((pos/1000)),$s" >> "$OUT/subs_${tag}.csv"
    echo "  sample $tag @video ${pos}ms -> '${s}'"
  done
}

wait_track() { # tag: subtitle fetched? chip label or the engine's scan line
  local tag="$1"
  for _ in $(seq 1 60); do
    if grep -q "scan done\|map applied\|lined up\|startSync" "$OUT/logcat_$tag.txt" 2>/dev/null; then return 0; fi
    wake   # every iteration: the bar hides itself after 3.5 s
    dump "${tag}_track"
    if hastext "${tag}_track" "Subtitles ·" || hastext "${tag}_track" "Subtitles synced" || hastext "${tag}_track" "Syncing subtitles"; then
      return 0
    fi
    sleep 2
  done
  return 1
}

# ---------- S0: installs, first launch, settings, title page ----------
mark "SECTION S0 setup"; echo "== S0 setup =="
ls -la "$APK_DIR"

cat > "$OUT/body_main.json" <<EOF
{"url":"$BASE/media/master.m3u8","subs":["$BASE/media/sin.srt"],"imdb":"tt9999999","pageTitle":"CI Test Film","title":"CI Test Film","name":"CI Test Film","site":"ci","from":"CI Phone","pageUrl":"$BASE/"}
EOF
cat > "$OUT/body_wrong.json" <<EOF
{"url":"$BASE/media/master.m3u8","subs":["$BASE/media/wrong.srt"],"imdb":"tt9999999","pageTitle":"CI Test Film","title":"CI Test Film","name":"CI Test Film","site":"ci","from":"CI Phone","pageUrl":"$BASE/"}
EOF
cat > "$OUT/body_music.json" <<EOF
{"url":"$BASE/media/music.mp4","subs":["$BASE/media/music.srt"],"imdb":"tt8888888","pageTitle":"CI Music Film","title":"CI Music Film","name":"CI Music Film","site":"ci","from":"CI Phone","pageUrl":"$BASE/"}
EOF

$ADB install -r "$APK_DIR"/AnantPlay-Android-*.apk > "$OUT/install_android.txt" 2>&1
check "install_android_flavor" $?
timeout 60 $ADB shell am start -n $PKG/.Home > /dev/null 2>&1
sleep 8
dump "smoke_home"; shot "smoke_home"
hastext "smoke_home" "Home"; check "android_flavor_launches" $?

$ADB install -r "$APK_DIR"/AnantPlay-TV-*.apk > "$OUT/install_tv.txt" 2>&1
check "install_tv_flavor" $?
$ADB shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
$ADB shell am force-stop $PKG
timeout 60 $ADB shell am start -n $PKG/.Home > /dev/null 2>&1
sleep 10
dump "first_run"; shot "first_run"
for t in Continue OK Skip "Got it"; do
  if hastext "first_run" "$t"; then taptext "$t" "first_run" && sleep 2 && dump "first_run"; fi
done
shot "first_run_final"
hastext "first_run" "Home"; check "tv_flavor_launches" $?

# settings: WARP off (addon fetch must not be proxied), addon URL, auto subtitles Sinhala
timeout 60 $ADB shell am start -a android.intent.action.VIEW -d "anantplay://settings" > /dev/null 2>&1
sleep 3
dump "settings_top"
# Sections are collapsed by default ("+" headings hide their rows from uiautomator too):
# expand Connection for WARP, and Player for the subtitle rows.
find_and_tap "Connection" "settings_conn" || true
sleep 1
# WARP defaults ON: the row asks "Turn WARP off?" — if there is no confirm the tap silently
# started a stopped WARP, so tap again to get the confirm and land in the OFF state.
WARP_OK=1
if find_and_tap "WARP" "settings_warp"; then
  sleep 2; dump "warp_dialog"
  if hastext "warp_dialog" "Turn off"; then
    taptext "Turn off" "warp_dialog" && WARP_OK=0
  else
    if find_and_tap "WARP" "settings_warp2"; then
      sleep 2; dump "warp_dialog2"
      if hastext "warp_dialog2" "Turn off"; then taptext "Turn off" "warp_dialog2" && WARP_OK=0; fi
    fi
  fi
fi
check "warp_off" $WARP_OK
sleep 2; dump "settings_after_warp"; shot "settings_after_warp"

# Subtitle addon / Auto subtitles rows live under the Player section — expand it first.
find_and_tap "Player" "settings_player" || true
sleep 1

ADD_URL_OK=1
if find_and_tap "Subtitle addon" "settings_addon"; then
  sleep 2; dump "addon_dialog"
  EDIT=$(python3 - "$OUT/addon_dialog.xml" <<'EOF'
import re,sys,xml.etree.ElementTree as ET
try: t=ET.parse(sys.argv[1])
except Exception: sys.exit(1)
for n in t.iter("node"):
    if n.get("class","").endswith("EditText"):
        m=re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n.get("bounds",""))
        if m:
            l,tp,r,b=map(int,m.groups()); print((l+r)//2,(tp+b)//2); break
else: sys.exit(1)
EOF
)
  if [ -n "$EDIT" ]; then
    $ADB shell input tap $EDIT && sleep 1
    $ADB shell input text "http://10.0.2.2:8099/addon" && sleep 1
    dump "addon_dialog2"
    if hastext "addon_dialog2" "OK"; then taptext "OK" "addon_dialog2" && ADD_URL_OK=0; fi
  fi
fi
check "addon_url_set" $ADD_URL_OK
sleep 2; dump "settings_after_addon"; shot "settings_after_addon"

AUTO_OK=1
if find_and_tap "Auto subtitles" "settings_auto"; then
  sleep 2
  # The language list is alphabetical and long: Sinhala is below the fold —
  # find_and_tap dumps, scrolls and taps until it appears.
  if find_and_tap "Sinhala" "auto_dialog"; then AUTO_OK=0; fi
fi
check "auto_subs_sinhala" $AUTO_OK
sleep 2; dump "settings_final"; shot "settings_final"
hastext "settings_final" "Sinhala"; check "settings_shows_sinhala" $?

# title page (Cinemeta catalog over the network)
timeout 60 $ADB shell am start -a android.intent.action.VIEW -d "anantplay://title/movie/tt0111161" > /dev/null 2>&1
sleep 12
dump "title_page"; shot "title_page"
hastext "title_page" "Shawshank"; check "title_page_loads" $?

# ---------- Pass A: piecewise playback, measurement ----------
mark "SECTION Pass A: piecewise"; echo "== Pass A: piecewise =="
start_logcat s1a; start_poll s1a
cast_play "$OUT/body_main.json" s1a; check "cast_posted_s1a" $?
[ "$CAST_ASKED" = 1 ]; check "first_cast_shows_ask" $?
wait_playing s1a; check "playing_started" $?
wait_track s1a; check "subtitle_track_loaded" $?
sample_subs s1a $(seq 30 30 1140)
wait_pos 595 || true
stop_bg

# ---------- Pass B: seek / pause / rotate / quality ----------
mark "SECTION Pass B: interactions"; echo "== Pass B: interactions =="
start_logcat s1b; start_poll s1b
cast_play "$OUT/body_main.json" s1b; check "cast_posted_s1b" $?
[ "$CAST_ASKED" = 0 ]; check "replay_skips_ask" $?
wait_playing s1b; check "replay_started" $?
wait_track s1b; check "replay_track_loaded" $?
# engine settles from scratch on a new play: wait for the first map apply
APPLY1=1
for _ in $(seq 1 120); do
  grep -q "map applied\|map restored" "$OUT/logcat_s1b.txt" 2>/dev/null && { APPLY1=0; break; }
  sleep 1
done
check "fresh_play_map_apply" $APPLY1

# seek to 660 s (inside the +40 segment [600,900))
date +%s%3N > "$OUT/seek_wall_ms.txt"
curl -s -m 10 "http://127.0.0.1:8765/do?a=seek&to=660000" > "$OUT/do_seek.json"
sleep 8; wait_pos 660 || true
sleep 15   # refit + re-apply after the seek
dump "s1b_seek"; shot "s1b_seek"
S=$(python3 ui.py sub "$OUT/s1b_seek.xml"); echo "  after seek: '$S'"
[ -n "$S" ]; check "seek_subtitle_visible" $?

# pause / resume: position must freeze
P1=$(status_pos)
curl -s -m 10 "http://127.0.0.1:8765/do?a=toggle" > /dev/null
sleep 4
P2=$(status_pos)
sleep 3
P3=$(status_pos)
echo "  pause: $P1 -> $P2 -> $P3"
{ [ "$P2" = "$P3" ] && [ "$P1" != "$P2" ]; }; check "pause_freezes_position" $?
curl -s -m 10 "http://127.0.0.1:8765/do?a=toggle" > /dev/null
sleep 4
P4=$(status_pos)
[ "$P4" -gt "$P3" ] 2>/dev/null; check "resume_continues" $?

# rotate to landscape and back: the screen must actually rotate and the subtitle survive
screen_orient() { # dumpfile -> landscape|portrait|unknown
  python3 - "$1" <<'EOF'
import sys, re, xml.etree.ElementTree as ET
try:
    t = ET.parse(sys.argv[1])
except Exception:
    print("unknown"); sys.exit()
w = h = 0
for n in t.iter("node"):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
    if m:
        l, tp, r, b = map(int, m.groups())
        w, h = max(w, r), max(h, b)
print("landscape" if w > h else ("portrait" if h > w else "unknown"))
EOF
}
$ADB shell settings put system accelerometer_rotation 0
$ADB shell settings put system user_rotation 1
sleep 10   # a rotation may recreate the player: give it time to re-prepare before the dump
wake
dump "s1b_land"; shot "s1b_land"
SL=$(python3 ui.py sub "$OUT/s1b_land.xml"); echo "  landscape sub: '$SL'"
hastext "s1b_land" "Subtitles"; check "landscape_chip_present" $?
$ADB shell settings put system user_rotation 0
sleep 10
wake
dump "s1b_port"; shot "s1b_port"
SP=$(python3 ui.py sub "$OUT/s1b_port.xml"); echo "  back-to-portrait sub: '$SP'"
[ -n "$SP" ]; check "portrait_subtitle_present" $?
O_LAND=$(screen_orient "$OUT/s1b_land.xml")
O_PORT=$(screen_orient "$OUT/s1b_port.xml")
echo "orientation: after user_rotation=1 -> $O_LAND; after user_rotation=0 -> $O_PORT" | tee "$OUT/rotation_evidence.txt"
# this TV image maps rotation 1 to portrait and 0 to landscape (ROTATION_90 on a
# landscape-natural display) — what matters is that the two differ and are known
{ [ "$O_LAND" != "$O_PORT" ] && [ "$O_LAND" != "unknown" ] && [ "$O_PORT" != "unknown" ]; }; check "rotation_applies" $?

# quality switch: tap the Quality chip, pick the variant that is NOT playing
wake
dump "s1b_quality_pre"
PRE=$(python3 ui.py has "$OUT/s1b_quality_pre.xml" "Quality ·" || true)
echo "  quality chip: '$PRE'"
if echo "$PRE" | grep -q "360p"; then OTHER=720p; else OTHER=360p; fi
taptext "Quality" "s1b_quality_pre"
sleep 3; dump "s1b_quality_sheet"; shot "s1b_quality_sheet"
QOK=1
if hastext "s1b_quality_sheet" "$OTHER"; then taptext "$OTHER" "s1b_quality_sheet" && QOK=0; fi
check "quality_sheet_tap" $QOK
sleep 10
status_playing; check "playing_after_quality" $?
wake
dump "s1b_final"; shot "s1b_final"
hastext "s1b_final" "Subtitles synced" || hastext "s1b_final" "Subtitles ·"
check "chip_label_not_off" $?
SF=$(python3 ui.py sub "$OUT/s1b_final.xml"); echo "  after quality: '$SF'"
[ -n "$SF" ]; check "subtitle_after_quality" $?
curl -s -m 10 "http://127.0.0.1:8765/do?a=stop" > /dev/null
stop_bg

# ---------- S3: wrong-movie file never applied ----------
mark "SECTION S3: wrong file"; echo "== S3: wrong file =="
start_logcat s3; start_poll s3
cast_play "$OUT/body_wrong.json" s3; check "cast_posted_s3" $?
wait_playing s3; check "wrong_playing" $?
sample_subs s3 30 90 150 180
stop_bg

# ---------- S4: music over a cut: no applies while music plays ----------
mark "SECTION S4: music"; echo "== S4: music =="
start_logcat s4; start_poll s4
cast_play "$OUT/body_music.json" s4; check "cast_posted_s4" $?
wait_playing s4; check "music_playing" $?
sample_subs s4 30 90 140 170 200 230 260 300 340
wait_pos 350 || true
stop_bg

mark "SECTION summary"; echo "== summary =="
printf 'PASS %d / FAIL %d\n' "${#PASS[@]}" "${#FAIL[@]}" | tee "$OUT/run_summary.txt"
for f in "${FAIL[@]}"; do echo "FAILED: $f" | tee -a "$OUT/run_summary.txt"; done
[ "${#FAIL[@]}" -eq 0 ]
