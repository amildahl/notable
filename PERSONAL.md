# Notable Personal

Upstream `main` plus my feature branches, as an app of its own beside a stock Notable. This file, `scripts/` and the
changes that keep the two apps apart exist only on the `personal` branch.

## Branches

All features are done and pass their automated tests. Every one still needs the hand check below.

| Branch | What it adds | Upstream? |
| --- | --- | --- |
| `feat/page-cut-improvements` | Insert or close up space below a line. Builds on upstream PR #496, whose two commits keep their author. | candidate |
| `feat/selection-autoscroll` | Dragging a selection to the edge scrolls the page. | candidate |
| `feat/selection-rotate-flip` | Rotate by 90° and flip selected ink. The buttons hide when images are selected. | candidate |
| `feat/personal-db` | `personal.db`, beside upstream's database. The branches marked * build on it. | no |
| `feat/ink-blocks` * | Group ink; hold a finger on it to select and drag the block. | no |
| `feat/writable-margins` | Option to include margin ink in a PDF export. Upstream already has the margins themselves (#412). | candidate |
| `feat/pdf-annotation-save` | Save ink into a copy of the original PDF, as annotations. | candidate |
| `feat/handwriting-recognition` * | Search handwriting with the tablet's own recognizer. A port, as the code of #432 is not public: from ivanlee1999's fork and jdkruzr/aragonite (GPL-3.0, credited in the files). Another engine goes behind `HandwritingRecognizer`. | |
| `feat/obsidian-export` * | Export to a folder of Markdown notes. Builds on recognition. | |
| `feat/share-to-notable` | Share a PDF or a web article to a new notebook. A page that can't be read opens in the app, to sign in and import it from there. Three commits. | |
| `feat/sketch-to-mermaid` * | Turn a sketched sequence diagram into a drawn one with the Claude API. | no |

## Check by hand on the tablet

An emulator has no e-ink screen, no pen and no BOOX firmware, so nothing below has been seen working on a BOOX.

First of all:

1. Notable Personal installs beside stock Notable, and stock still shows its own notes afterwards.
2. Pen: writing feels as quick as in stock Notable, also with handwriting recognition on.

Space (lasso, then draw a line across the page):

3. Drag down: ink and images below the line move together. Drag up: the gap closes and stops before the ink above.
4. A slightly slanted drag stays vertical; a clearly sideways one moves sideways.
5. Drag twice, undo twice: each undo takes back one drag. Leave the page and return: it was saved.

Selection:

6. Drag one to the bottom edge and hold. The page scrolls, the selection stays under the finger, and all stops when it
   lifts. The same at the top edge, and zoomed in.
7. Rotate and flip handwriting made with each pen you use. Fountain and brush strokes keep their look.
8. All buttons above a selection fit on the screen, and are large enough to hit.
9. Group some ink, put it down, and hold a finger on it. It is selected at once and follows the finger. A hold beside it
   does what it did before. A resting palm does not grab blocks while you write.
10. Copy the block, erase a part of it, undo, restart the app: it is still a block, and the copy is another one.
11. Refresh: during 3, 6 and 9, is the flicker acceptable, and is any ghost left once the finger lifts?

PDF:

12. Settings → General: turn on "Show ink beside the page in PDF exports", write beside a page, and export.
13. In a notebook made from a PDF: menu → "Save book ink into a copy of its PDF". Open the copy in another reader, on a
    computer too: ink in place, text can be selected. The original is unchanged. Fountain, brush and calligraphy
    strokes vary in width as in Notable (seen only in MuPDF and Poppler so far).

Handwriting recognition (Settings → General; the setting shows only if the firmware has the recognizer):

14. The setting is there. If not, this tablet lacks the recognizer, and nothing else should look different.
15. Turn it on, write, wait some ten seconds, and search from the library. Try your language: the list is a guess at
    what the firmware knows.

Obsidian (Settings → General → choose a folder in the vault):

16. Export a page and a notebook from the menu. Obsidian shows image, text and dates, and the `source` link opens the page.
17. Write something of your own in the note, outside the marked part, and export again: it is kept.
18. Turn on updating at close, close a notebook, and look at its note.

Sharing:

19. From the file manager and from the browser, share a PDF to "New notebook in Notable Personal".
20. From the browser, share an article. Then one that needs a login: it opens in Notable, under the name of its site.
    Sign in, open the article, scroll through it, and tap "Import this page". Compare the end of it with the original.
    Try the sites you read: only a practice site was tried so far.

Sketch to Mermaid (Settings → General; needs an API key from the Claude Console, billed to you):

21. **No real answer has been seen yet**, as there was no key: the API was reached, and refused a wrong one. Sketch a sequence diagram, select it,
    press the branch button, send it, and insert the result.
22. Turn the network off and try; try a wrong key; cancel while it waits. Each time the page is as it was.
23. Select the inserted diagram: the `<>` button copies its Mermaid source. The Obsidian note has it as a code block.

## Good to know

- On an emulator, a slow pen stroke is cut off after a moment. Upstream `main` does the same there. It is the drawing
  code for tablets other than BOOX, so expect no trouble on a BOOX, but look out for it in check 2.
- Space: what is "below the line" is decided by the middle of a stroke or image, not by whether the line touches it. On a
  page with a fixed sheet, ink pushed down can go past the sheet's end. It is kept, and undo brings it back.
- Ink saved into a PDF: fountain, brush and calligraphy strokes keep their varying width. Pencil and charcoal lose
  their texture and get one width. A program that edits the ink may redraw it with one width. Images are left out, and so is ink on pages that do not show that PDF; the message says how many. Always a new file, never the original.
- Obsidian notes are found again by their `source`, among the notes directly in the folder. Moving one makes a new one.
- Web articles are first read without cookies, as a stranger sees them. A page that needs a login, is built by
  JavaScript or says it is for subscribers opens in the app instead. From there only what you can see is imported: what
  a site hides, blurs or cuts off stays out, and so do images that need the sign-in. Expand a "read more" and close
  notices first.
- Sign-ins made there stay on the tablet, in the app's private storage and in no backup, until you tap "Forget
  sign-ins". "Sign in with Google" does not work there: Google blocks it in every app's web view.
- An article with a Chinese, Japanese or Korean character makes a PDF of 20 MB.
- Sketch to Mermaid is off by default. Only the picture of the selection is sent, after a dialog that says so, to
  `claude-opus-5-6`; Anthropic keeps API requests to this model for 30 days. If a safety check stops a request, another
  Claude model may answer it. The key is encrypted with the Android Keystore, in the app's private storage. It is not in
  the notes folder, so it does not move with a copy of the notes. Mermaid is drawn on the tablet, by a bundled copy.

## Rebuilding

    scripts/rebuild-personal.sh

It merges the branches listed at its top onto the latest upstream `main`, applies the commits made on `personal` itself,
builds and tests, and only then moves `personal`. The one before stays as `personal-previous`. On a conflict it stops
and says where; resolve it there, commit, and run it again.

- Fix a feature on its own branch, then rebuild. A commit on `personal` is for what only `personal` needs.
- Unplug the tablet before `./gradlew connectedDebugAndroidTest`, or set `ANDROID_SERIAL` to an emulator: the tests
  uninstall the app afterwards.
- The conflicts between today's branches are resolved already. git keeps those resolutions in this clone only
  (`.git/rr-cache`), so a rebuild in a fresh clone asks for them again.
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
