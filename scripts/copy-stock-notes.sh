#!/usr/bin/env bash
# Copies the notes of a stock Notable on the connected tablet into Notable Personal. The stock notes are only read.
# See "Copying notes from stock Notable" in PERSONAL.md.
#
#   scripts/copy-stock-notes.sh            stops if Notable Personal has notes already
#   scripts/copy-stock-notes.sh --replace  replaces them; the old ones stay on the tablet, renamed
set -euo pipefail

ADB="${ADB:-$(command -v adb || echo "$HOME/Android/Sdk/platform-tools/adb")}"
STOCK=/sdcard/Documents/notabledb
PERSONAL=/sdcard/Documents/notabledb-personal
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

on_tablet() { "$ADB" shell "$@"; }

stamp="$(date +%Y%m%d-%H%M%S)"
backup="${NOTABLE_BACKUPS:-$HOME/notable-backups}/$stamp"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

on_tablet "test -f $STOCK/app_database" || { echo "No stock Notable notes at $STOCK" >&2; exit 1; }
if on_tablet "test -e $PERSONAL/app_database" && [[ "${1:-}" != --replace ]]; then
    echo "Notable Personal has notes already. Run with --replace to put the stock notes in their place." >&2
    exit 1
fi

echo "== Closing both apps"
on_tablet am force-stop com.ethran.notable
on_tablet am force-stop com.ethran.notable.personal

echo "== Backing up to $backup"
mkdir -p "$backup"
"$ADB" pull "$STOCK" "$backup/" >/dev/null
[[ -s "$backup/notabledb/app_database" ]] || { echo "The backup has no database. Nothing was changed." >&2; exit 1; }

echo "== Pointing the copy at its own files"
cp -r "$backup/notabledb" "$work/notabledb-personal"
python3 -I "$here/repoint_notes.py" "$work/notabledb-personal"

echo "== Copying to $PERSONAL"
if on_tablet "test -e $PERSONAL"; then on_tablet mv "$PERSONAL" "$PERSONAL.before-$stamp"; fi
"$ADB" push "$work/notabledb-personal" /sdcard/Documents/ >/dev/null
echo "Done. Open Notable Personal and check a few pages, with images and PDFs among them."
