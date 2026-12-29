#!/usr/bin/env bash
# Rebuilds the `personal` branch: upstream main, then the feature branches below, then the commits made on `personal`
# itself. It works in a worktree of its own, and moves `personal` only once the build and the tests have passed.
#
# On a conflict it stops there. Resolve it in that worktree and commit: git rerere remembers the resolution, so run
# the script again and it gets past it.
#
#   scripts/rebuild-personal.sh             rebuild on the latest upstream main
#   scripts/rebuild-personal.sh --no-fetch  rebuild on upstream main as last fetched
set -euo pipefail

# In merge order. A branch that builds on another comes after it.
FEATURES=(
    feat/page-cut-improvements
    feat/selection-autoscroll
    feat/selection-rotate-flip
    feat/personal-db
    feat/ink-blocks
    feat/writable-margins
    feat/pdf-annotation-save
    feat/handwriting-recognition
    feat/obsidian-export
    feat/share-to-notable
    feat/sketch-to-mermaid
)

SIGNING_ENV="${NOTABLE_SIGNING_ENV:-$HOME/.config/notable-personal/signing.env}"

stop() {
    printf '\n%s\n`personal` is unchanged.\n' "$*" >&2
    exit 1
}

in_next() { git -C "$next" "$@"; }

# Finishes a merge or cherry-pick that rerere resolved completely; stops on any other failure.
finish_with_rerere() {
    local what="$1" head="$2"
    shift 2
    if ! in_next rev-parse -q --verify "$head" >/dev/null; then stop "$what failed."; fi
    if [[ -n "$(in_next diff --name-only --diff-filter=U)" ]]; then
        in_next diff --name-only --diff-filter=U >&2
        stop "$what has conflicts in the files above. Resolve and commit them in $next, then run this again."
    fi
    GIT_EDITOR=true in_next "$@"
}

main() {
    local repo worktrees apk glue current branch commit
    repo="$(cd "$(git rev-parse --path-format=absolute --git-common-dir)/.." && pwd)"
    worktrees="$repo/../notable-worktrees"
    mkdir -p "$worktrees"
    worktrees="$(cd "$worktrees" && pwd)"
    next="$worktrees/personal-next"
    apk="$worktrees/notable-personal.apk"
    export JAVA_HOME="${JAVA_HOME:-/usr/lib/jvm/temurin-21-jdk}"

    [[ -r "$SIGNING_ENV" ]] || stop "No signing key: $SIGNING_ENV is missing (see PERSONAL.md)."
    # shellcheck source=/dev/null
    source "$SIGNING_ENV"
    current="$(git worktree list --porcelain | awk '/^worktree /{w=substr($0,10)} $0=="branch refs/heads/personal"{print w}')"
    if [[ -n "$current" && -n "$(git -C "$current" status --porcelain)" ]]; then
        stop "$current has uncommitted changes. Commit them first: only commits are carried over."
    fi
    if [[ -d "$next" ]]; then
        for head in MERGE_HEAD CHERRY_PICK_HEAD; do
            if in_next rev-parse -q --verify "$head" >/dev/null; then
                stop "$next has an unfinished conflict resolution. Commit it, or drop it with: git worktree remove --force $next"
            fi
        done
        git worktree remove --force "$next"
    fi

    [[ "${1:-}" == --no-fetch ]] || git fetch upstream
    # The commits made on `personal` itself: neither merges nor what they brought in.
    mapfile -t glue < <(git rev-list --reverse --first-parent --no-merges upstream/main..personal)
    [[ ${#glue[@]} -gt 0 ]] || stop "Found no personal-only commits on \`personal\`, which can't be right."

    git worktree add -q --no-track -B personal-next "$next" upstream/main
    cp "$repo/local.properties" "$next/"
    for branch in "${FEATURES[@]}"; do
        echo "== Merging $branch"
        in_next -c rerere.enabled=true -c rerere.autoupdate=true merge -q --no-ff -m "Merge $branch" "$branch" ||
            finish_with_rerere "Merging $branch" MERGE_HEAD commit -q --no-edit
    done
    for commit in "${glue[@]}"; do
        echo "== Applying $(git log -1 --format='%h %s' "$commit")"
        in_next -c rerere.enabled=true -c rerere.autoupdate=true cherry-pick --keep-redundant-commits "$commit" >/dev/null ||
            finish_with_rerere "Applying $commit" CHERRY_PICK_HEAD cherry-pick --continue
    done

    echo "== Building and testing"
    (cd "$next" && ./gradlew testDebugUnitTest :app:detekt assembleDebug) || stop "The build or the tests failed in $next."
    cp "$next/app/build/outputs/apk/debug/app-debug.apk" "$apk"

    git branch -f personal-previous personal
    if [[ -n "$current" ]]; then git -C "$current" reset -q --keep personal-next; else git branch -f personal personal-next; fi
    git worktree remove --force "$next"
    git branch -q -D personal-next
    echo
    echo "personal is now $(git log -1 --format='%h' personal); the one before is personal-previous."
    echo "Install: adb install -r $apk"
    echo "Push:    git push --force-with-lease origin personal"
}

# Read whole before it runs: moving `personal` replaces this file.
main "$@"
exit
