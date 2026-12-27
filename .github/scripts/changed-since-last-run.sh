#!/usr/bin/env bash
# Says whether a scheduled run has anything to test: run=true or run=false in GITHUB_OUTPUT. The arguments are the
# paths that count, in order, the last match wins and a leading ! excludes. * also matches /.
#
# The reference is the last run of this workflow on main that finished, passed or not: a commit that failed is not
# run again by itself. A cancelled run says nothing of the code and does not count. Any doubt (API error, rewritten
# history, too many files to list) means run.
#
# Needs GH_TOKEN with actions: read and contents: read.
set -euo pipefail

decide() {
  echo "run=$1" >> "$GITHUB_OUTPUT"
  echo "$2" | tee -a "$GITHUB_STEP_SUMMARY"
  exit 0
}

counts() {
  local pattern result=1
  for pattern in "${patterns[@]}"; do
    # shellcheck disable=SC2053 # the right side is a pattern
    if [[ $pattern == !* ]]; then
      [[ $1 == ${pattern#!} ]] && result=1
    else
      [[ $1 == $pattern ]] && result=0
    fi
  done
  return $result
}

patterns=("$@")
# owner/repo/.github/workflows/ci.yml@refs/heads/main
workflow=${GITHUB_WORKFLOW_REF%@*}
workflow=${workflow##*/}

last=$(gh api "repos/$GITHUB_REPOSITORY/actions/workflows/$workflow/runs?branch=main&status=completed&per_page=50" --jq '
  [.workflow_runs[]
    | select(.event != "pull_request" and (.conclusion | IN("success", "failure", "timed_out")))
    | "\(.head_sha) \(.run_number) \(.conclusion)"][0] // ""') || decide true "The past runs could not be read"
[ -n "$last" ] || decide true "No finished run on main yet"
read -r sha number conclusion <<< "$last"
since="run $number ($conclusion, ${sha:0:7})"

[ "$sha" != "$GITHUB_SHA" ] || decide false "main has not moved since $since"

# The files all come with the first page, 300 at most: per_page only counts the commits.
changes=$(gh api "repos/$GITHUB_REPOSITORY/compare/$sha...$GITHUB_SHA?per_page=1" --jq '
  "\(.status) \(.files | length)", (.files[] | .filename, (.previous_filename // empty))') \
  || decide true "The changes since $since could not be read"
read -r status files <<< "${changes%%$'\n'*}"
[ "$status" = ahead ] || decide true "main was rewritten since $since"
[ "$files" -lt 300 ] || decide true "Too many files changed since $since to list them"

while IFS= read -r file; do
  if counts "$file"; then decide true "$file changed since $since"; fi
done < <(tail -n +2 <<< "$changes")
decide false "Nothing this workflow covers has changed since $since"
