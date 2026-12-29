# Notable Personal

Upstream `main` plus my feature branches, as an app of its own beside a stock Notable. This file, `scripts/` and the
changes that keep the two apps apart exist only on the `personal` branch.

## Branches

| Branch | Status | Upstream? |
| --- | --- | --- |
| `feat/page-cut-improvements` | Done; hand check pending. Builds on upstream PR #496, whose two commits keep their author. | candidate |
| `feat/selection-autoscroll` | Done; hand check pending. | candidate |
| `feat/selection-rotate-flip` | Not started. The buttons will hide when images are selected. | candidate |
| `feat/personal-db`, `feat/ink-blocks` | Not started | no |
| `feat/writable-margins` | Not started. Upstream has the margins (#412); what is left is margin ink in PDF exports. | |
| `feat/pdf-annotation-save` | Not started | |
| `feat/handwriting-recognition` | Not started. The code of #432 is not public, so this will be a port. | |
| `feat/obsidian-export` | Not started | |
| `feat/share-to-notable` | Not started | |
| `feat/sketch-to-mermaid` | Not started | no |

## Check by hand on the tablet

An emulator has no e-ink screen and no pen, so nothing below has been seen working on a BOOX.

1. Notable Personal installs beside stock Notable, and stock still shows its own notes afterwards.
2. Pen: writing feels as quick as in stock Notable.
3. Space: with the lasso, draw a line across the page and drag down. Ink and images below it move together.
4. Space: drag up. The gap closes and stops before the ink above the line.
5. Space: a slightly slanted drag stays vertical; a clearly sideways one moves sideways.
6. Space: drag twice, then undo twice. Each undo takes back one drag. Leave the page and return: it was saved.
7. Selection: drag one to the bottom edge and hold. The page scrolls, the selection stays under the finger, and all
   stops when it lifts. The same at the top edge, and zoomed in.
8. Refresh: during 3 and 7, is the flicker acceptable, and is any ghost left once the finger lifts?

Good to know:

- What is "below the line" is decided by the middle of a stroke or image, not by whether the line touches it.
- On a page with a fixed sheet, ink pushed down can go past the sheet's end. It is kept, and undo brings it back.

## Rebuilding

    scripts/rebuild-personal.sh

It merges the branches listed at its top onto the latest upstream `main`, applies the commits made on `personal` itself,
builds and tests, and only then moves `personal`. The one before stays as `personal-previous`. On a conflict it stops
and says where; resolve it there, commit, and run it again.

- Fix a feature on its own branch, then rebuild. A commit on `personal` is for what only `personal` needs.
- Unplug the tablet before `./gradlew connectedDebugAndroidTest`, or set `ANDROID_SERIAL` to an emulator: the tests
  uninstall the app afterwards.
- To add a feature, add its branch to `FEATURES` in the script and commit that on `personal`.

## Signing key

`~/.config/notable-personal/` holds the key and its passwords, outside the repository. **Back it up**, in 1Password for
one: an update signed with another key does not install, and uninstalling loses the app's settings and permissions.
(The notes are in `Documents` and stay.)

## Kept apart from stock Notable

| | Stock | Personal |
| --- | --- | --- |
| Application id | `com.ethran.notable` | `com.ethran.notable.personal` |
| Notes | `Documents/notabledb` | `Documents/notabledb-personal` |
| Exports, linked files | `Documents/notable` | `Documents/notable-personal` |
| Folder on a WebDAV server | `/notable` | `/notable-personal` |

The Firebase dependency is gone: nothing used it, and its `google-services.json` names only the stock app.

Still shared: both apps open `notable://` links, so Android asks which one to use, and the PDF receiver of both uses the
same port, so run it in one of them at a time.

## Copying notes from stock Notable

With the tablet connected over USB:

    scripts/copy-stock-notes.sh

It closes both apps, backs the stock notes up to `~/notable-backups/`, and gives Notable Personal a copy. The stock
notes are only read. Images and PDFs are stored by absolute path, so the script points the copy at its own files and
lists any that are missing or lie outside the data folder. In the copy, sync is off and linked `.xopp` files are let go.

Once Notable Personal has been opened it has a database, if an empty one, and the script stops. `--replace` puts the
stock notes in place of what is there, and renames the old folder on the tablet rather than deleting it.

The copy works while Notable Personal's database version is not older than stock's: rebuild on the latest upstream first.
