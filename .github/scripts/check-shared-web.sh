#!/usr/bin/env bash
# Plays, from the repository root, everything the verification of the apps does not know yet: the shared module and its
# tests in Kotlin and in JavaScript, the conformance suite and the Docker server with its client, the crypto formats of
# :core, then the site against the module and the server just built. A vector added under spec/ with no implementation on
# one side fails here, on that side.
#
# Every step runs, so that one run tells everything that is red; the exit code is 0 only if every step passed, 75 if the
# builder was not available (nothing was run), else 1. A step whose input another one makes is skipped when that one failed.
#
#   GRADLE   what runs Gradle, default gradle-ser5 (it brings the module and the jars of the site back to this tree)
#   Node comes from the PATH, at the version web/package.json asks for (engines.node). So does pnpm (packageManager); without a
#   pnpm in the PATH, `corepack pnpm@<that version>` is used.
#
# The site is installed from its lockfile with `pnpm install --frozen-lockfile`.
set -u

GRADLE=${GRADLE:-gradle-ser5}
root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
cd "$root" || exit 1
read -r -a gradle <<< "$GRADLE"

failed=()
builder_down=0

step() { # name, command...
  local name=$1
  shift
  echo "::group::$name"
  "$@"
  local rc=$?
  echo "::endgroup::"
  if [ "$rc" -ne 0 ]; then
    echo "::error::$name failed ($rc)"
    failed+=("$name")
    [ "$rc" -eq 75 ] && builder_down=1
  fi
  return "$rc"
}

skip() { echo "::error::$1 skipped: $2"; failed+=("$1 (skipped)"); }

PNPM=(pnpm)
command -v pnpm > /dev/null 2>&1 || PNPM=(corepack "pnpm@$(sed -n 's/.*"packageManager": *"pnpm@\(.*\)".*/\1/p' web/package.json | head -1)")

# The version of Node and of pnpm that web/ asks for, read from its package.json.
wanted() { sed -n "s/.*\"$1\": *\"\\(.*\\)\".*/\\1/p" web/package.json | head -1; }

check_tools() {
  local node_wanted pnpm_wanted node_has pnpm_has
  node_wanted=$(wanted node)
  pnpm_wanted=$(wanted packageManager)
  pnpm_wanted=${pnpm_wanted#pnpm@}
  node_has=$(node --version 2> /dev/null)
  node_has=${node_has#v}
  pnpm_has=$("${PNPM[@]}" --version 2> /dev/null)
  if [ -z "$node_wanted" ] || [ -z "$pnpm_wanted" ]; then
    echo "web/package.json names no node or pnpm version"
    return 1
  fi
  [ "$node_has" = "$node_wanted" ] || { echo "Node $node_wanted wanted, found '${node_has:-none}'"; return 1; }
  [ "$pnpm_has" = "$pnpm_wanted" ] || { echo "pnpm $pnpm_wanted wanted, found '${pnpm_has:-none}'"; return 1; }
}

# The module of the site and the jars of the server first, on their own: they are written where the site reads them
# (web/src/shared, server/build/outputs/server) and brought back here, and a red suite must not keep the site from being checked.
step "Gradle: module and jars" \
  "${gradle[@]}" --back web/src/shared --back server/build/outputs/server --console=plain :shared:webModule :server:serverJars
build_rc=$?

# Then every suite, with --continue so that a red one does not hide the others.
step "Gradle: suites" \
  "${gradle[@]}" --continue --console=plain \
  :shared:jvmTest :shared:jsTest :spec-store:test :server:test :sync-client:test \
  :core:jvmTest --tests 'io.github.zimbrel.qorvel.core.crypto.*'
gradle_rc=$?

step "Node and pnpm at the versions of web/" check_tools
tools_rc=$?

if [ "$builder_down" -eq 1 ]; then
  skip "web" "no builder, so no module and no server"
elif [ "$build_rc" -ne 0 ]; then
  skip "web" "the module or the server was not built"
elif [ "$tools_rc" -ne 0 ]; then
  skip "web" "Node or pnpm is not the version asked for"
else
  cd web || exit 1
  if step "web: pnpm install --frozen-lockfile" "${PNPM[@]}" install --frozen-lockfile; then
    step "web: pnpm run check" "${PNPM[@]}" run check
    step "web: pnpm run check:server" "${PNPM[@]}" run check:server
  else
    skip "web: checks" "the install failed"
  fi
  cd "$root" || exit 1
fi

echo
if [ "$builder_down" -eq 1 ]; then
  echo "The builder was not available: nothing was checked."
  exit 75
fi
if [ "${#failed[@]}" -ne 0 ] || [ "$gradle_rc" -ne 0 ] || [ "$build_rc" -ne 0 ]; then
  printf 'Failed: %s\n' "${failed[*]}"
  exit 1
fi
echo "Everything passed."
