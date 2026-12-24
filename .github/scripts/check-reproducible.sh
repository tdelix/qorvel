#!/usr/bin/env bash
# Builds the release APKs of HEAD twice, in two clones of different paths (the second with another time zone, locale and umask),
# unsigned, one per ABI, for the github and the fdroid flavours, and compares them byte for byte. Exit 0 only if every APK is
# identical. Nothing is signed or published. Run from the repository root; extra arguments go to Gradle (CI passes none).
set -eu

root=$(git rev-parse --show-toplevel)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
# REPRODUCIBLE_TASKS narrows it on a small machine (a flavour at a time).
read -r -a tasks <<< "${REPRODUCIBLE_TASKS:-:app-tv:assembleGithubRelease :app-tv:assembleFdroidRelease}"

build() { # directory, then the environment of the build
  local dir=$1
  shift
  git clone -q --no-hardlinks "$root" "$dir"
  git -C "$dir" checkout -q "$(git -C "$root" rev-parse HEAD)"
  # No key: the APKs stay unsigned, which is what is compared. No build cache either: both builds really run.
  (cd "$dir" && env -u QORVEL_KEYSTORE_FILE -u QORVEL_STORE_PASSWORD -u QORVEL_KEY_ALIAS -u QORVEL_KEY_PASSWORD "$@" \
    ./gradlew --no-daemon --no-build-cache --no-configuration-cache --console=plain -Pqorvel.abiSplits=true "${tasks[@]}" "${GRADLE_ARGS[@]}")
}

GRADLE_ARGS=("$@")
build "$work/first/qorvel" TZ=UTC LC_ALL=C.UTF-8
(umask 077; build "$work/second/another-place/qorvel" TZ=Asia/Tokyo LC_ALL=C)

status=0
for apk in $(cd "$work/first/qorvel/app-tv/build/outputs/apk" && find . -name '*-release-unsigned.apk' | sort); do
  a="$work/first/qorvel/app-tv/build/outputs/apk/$apk"
  b="$work/second/another-place/qorvel/app-tv/build/outputs/apk/$apk"
  if cmp -s "$a" "$b"; then
    echo "identical  $(sha256sum < "$a" | cut -c1-16)  $apk"
  else
    echo "DIFFERENT  $apk"
    status=1
  fi
done
[ -n "${apk:-}" ] || { echo "no APK built"; exit 1; }
exit $status
