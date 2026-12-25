#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Run only in an Actions checkout. Reify fetched refs locally for Takt, while
# keeping the checkout and its tested tree at the exact event or companion SHA.
set -euo pipefail

checkout=${1:?Supply the Actions checkout}
revision=${2:?Supply the exact qualified commit}
ref=${3:?Supply the full GitHub ref}
cd "$checkout"
[[ "$revision" =~ ^[0-9a-f]{40}$ && "$(git rev-parse HEAD)" == "$revision" ]]
[[ "$(git rev-parse --is-shallow-repository)" == false ]]
git switch --detach "$revision" >&2
git update-ref refs/heads/main "$(git rev-parse --verify 'refs/remotes/origin/main^{commit}')"
while read -r line tip; do
    if [[ "$line" =~ ^release/(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.x$ ]]; then
        git update-ref "refs/heads/$line" "$tip"
    fi
done < <(git for-each-ref --format='%(refname:strip=3) %(objectname)' refs/remotes/origin/release/)

case "$ref" in
    refs/heads/*)
        branch=${ref#refs/heads/}
        git check-ref-format "refs/heads/$branch"
        git update-ref "refs/heads/$branch" "$(git rev-parse --verify "refs/remotes/origin/$branch^{commit}")"
        ;;
    refs/pull/*/merge)
        [[ "$ref" =~ ^refs/pull/[1-9][0-9]*/merge$ && "$ref" == "${GITHUB_REF:-}" && "$revision" == "${GITHUB_SHA:-}" ]]
        branch=${ref#refs/}
        git update-ref "refs/heads/$branch" "$revision"
        ;;
    *)
        printf 'Unsupported qualification ref %s; select an exact commit on a named branch.\n' "$ref" >&2
        exit 2
        ;;
esac
[[ "$(git rev-parse HEAD)" == "$revision" ]]
printf '%s\n' "$branch"
printf '%s commit=%s tree=%s branch=%s branch_tip=%s main=%s\n' \
    "$checkout" "$revision" "$(git rev-parse 'HEAD^{tree}')" "$branch" \
    "$(git rev-parse "refs/heads/$branch")" "$(git rev-parse refs/heads/main)" >&2
