#!/usr/bin/env bash
# Cut a ringtone from a song you own, for this checkout's phone only (never published):
#   scripts/make-clip.sh SONG START NAME [SECONDS]
#   scripts/make-clip.sh ~/Music/some-song.mp3 1:02 some-song 25
# Writes personal/assets/ringtones/NAME.ogg (git-ignored): mono, faded in and out, loudness matched.
# The next scripts/deploy.sh packages it into the launcher; then make it the ringtone with
#   scripts/adb.sh shell settings put system ringtone content://uk.me.jamez.doovdroid.ringtone/NAME.ogg
# (Caller announcements only happen with the British ring, so they stop while it's in use.)
set -euo pipefail
. "$(dirname "$0")/lib.sh"
[ $# -ge 3 ] || { sed -n '2,9p' "$0"; exit 2; }
src=$1 start=$2 name=$3 len=${4:-25}
[[ $name =~ ^[a-z0-9][a-z0-9._-]*$ ]] || { echo "NAME: lower-case letters, digits, - . _ only" >&2; exit 2; }
out=$DOOV_ROOT/personal/assets/ringtones/$name.ogg
mkdir -p "$(dirname "$out")"
fade_out=$(( len - 2 ))
ffmpeg -loglevel error -y -ss "$start" -t "$len" -i "$src" -vn -ac 1 -ar 44100 \
  -af "afade=t=in:d=0.3,afade=t=out:st=$fade_out:d=2,loudnorm=I=-14:TP=-1:LRA=11" \
  -c:a libvorbis -q:a 5 -metadata title="$name" "$out"
echo "$out"
