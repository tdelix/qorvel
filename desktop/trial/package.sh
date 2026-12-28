#!/bin/sh
# Makes the archive of the engine trial: the streams, generated here with ffmpeg and never committed, beside what
# `:desktop:trialProgram` built. Usage: package.sh [new archive.tar.xz]; without one, the streams alone.
set -eu
cd "$(dirname "$0")/.."
program=build/outputs/trial/qorvel-essai-moteurs
[ -d "$program/lib" ] || { echo "run :desktop:trialProgram first" >&2; exit 1; }
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Three loops of 5.12 s, of which the middle one is kept: its sound and its pictures then go on from its end to its beginning.
stream() { # name, pictures a second, pictures in a loop, encoder and its options
    name=$1 fps=$2 pictures=$3
    shift 3
    [ -s "$program/flux/$name.ts" ] && return
    nice ffmpeg -v error -y \
        -f lavfi -i "testsrc2=size=1920x1080:rate=$fps,noise=alls=10:allf=t,format=yuv420p" \
        -f lavfi -i "sine=frequency=500:sample_rate=48000,volume=0.3,aformat=channel_layouts=stereo" \
        -t 15.36 "$@" -g $((fps * 32 / 25)) -c:a aac -b:a 128k "$work/$name.mp4"
    # One track at a time: ffmpeg ends both as soon as one has all it was asked for.
    ffmpeg -v error -y -ss 5.12 -i "$work/$name.mp4" -map 0:v -c copy -frames:v "$pictures" "$work/$name.video.nut"
    ffmpeg -v error -y -ss 5.12 -i "$work/$name.mp4" -map 0:a -c copy -frames:a 240 "$work/$name.sound.nut"
    ffmpeg -v error -y -i "$work/$name.video.nut" -i "$work/$name.sound.nut" -map 0 -map 1 -c copy \
        -muxpreload 0 -muxdelay 0 -metadata service_provider=QorveL -metadata service_name="$name" -f mpegts "$program/flux/$name.ts"
}
mkdir -p "$program/flux"
x264="-c:v libx264 -preset fast -profile:v high -bf 2 -x264-params open-gop=0:scenecut=0:threads=3"
x265="-c:v libx265 -preset fast -x265-params open-gop=0:scenecut=0:bframes=2:log-level=error:pools=3"
# shellcheck disable=SC2086
{
    stream h264-1080p25 25 128 $x264 -b:v 6M -maxrate 7M -bufsize 7M
    stream h264-1080p50 50 256 $x264 -b:v 8M -maxrate 9M -bufsize 9M
    stream hevc-1080p50 50 256 $x265 -b:v 5M -maxrate 6M -bufsize 6M
}
[ $# -eq 1 ] || exit 0
tar --owner=0 --group=0 --numeric-owner -C "$(dirname "$program")" -cJf "$1" "$(basename "$program")"
ls -l "$1"
