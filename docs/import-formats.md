# Import formats

Entry point: [ImportEngine](../app/src/main/java/com/ethran/notable/io/ImportEngine.kt).
Put each new format in its own file. Include your name and contact details in a comment at
the top. You're responsible for maintaining the format.

Overview
- Entrypoint: `ImportEngine.import(uri, options)` — a suspend `@WorkerThread` function returning
  `AppResult<List<String>, DomainError>` (the ids of the imported pages, or the error).
- Callers: the library's import buttons (`LibraryViewModel.onXoppFile` / `onPdfFile`) and
  `notable://` PDF links (`DeepLinkResolver.import`, which always links the file), and what another
  app shares (`SharedImporter`, which always copies: access to it can't be kept). The PDF receiver
  imports the first push of a file name through the same `DeepLinkResolver.import`
  (`PdfReceiver.findOrImport`).
- Options (ImportOptions):
    - saveToBookId: import into an existing book (TODO; `import` currently fails with `TODO()`)
    - folderId: parent folder for a newly created notebook
    - conflictStrategy: planned merge strategies (ImportConflictStrategy, TODO)
    - linkToExternalFile: link vs copy (used for PDFs)
    - fileType: optional MIME-type pre-check
    - bookTitle: optional notebook title override
- The file type is decided from the URI's MIME type or the file name's extension: either one
  matching is enough, so `book.pdf` reported as `text/plain` still imports as a PDF. The title
  override `bookTitle` is never used for this.
- XOPP is checked first, and it also accepts the generic MIME types `application/gzip` and
  `application/octet-stream`. So `book.pdf` reported as `application/octet-stream` goes to the XOPP
  importer, not the PDF one, and fails.
- Notebook title: `bookTitle` or the file's display name, with a `.xopp` / `.pdf` extension
  removed (any case). Letters of any script and punctuation stay; control characters and runs
  of whitespace become one space; trimmed, at most 100 characters. Exports make their own file
  names from it (`sanitizeFileName`).

Currently supported formats
- XOPP (Xournal++) — Maintainer: @Ethran
    - Detection: XoppFile.isXoppFile(mimeType, fileName) — MIME `application/x-xopp`,
      `application/gzip` or `application/octet-stream`, or a `.xopp` name
    - Handler: handleImportXopp
    - Creates a notebook with defaultBackgroundType = Native (blank)
    - XoppFile.importBook streams the gzipped XML with a pull parser: each `<page>` becomes a Page,
      strokes are saved in batches of 500, images (decoded into `notabledb/images`) are saved when
      the page ends. Coordinates and widths are scaled so that A4's width spans this screen's
      short side; per-point pressure (from the `width` attribute) is stored normalized to [0, 1].
      Page backgrounds and page sizes from the file are not imported: every page is an infinite
      canvas.
    - A file that can't be opened or read to its end, or has no pages, fails the import. The
      pages read before the error stay, as the file may be the only copy; the last one may be
      incomplete. A notebook without pages is deleted again.
- PDF — Maintainer: @Ethran
    - Detection: isPdfFile(mimeType, fileName) — MIME `application/pdf` or a `.pdf` name
    - Handler: handleImportPDF
    - `handleFileSaving` either copies the PDF into `notabledb/backgrounds/pdfs` (copy) or resolves the
      original file's path (link); a PDF with no readable pages is rejected before any notebook
      is created
    - Creates a notebook with defaultBackgroundType = AutoPdf and defaultBackground = that file path
    - importPdf creates one empty page per PDF page: backgroundType `pdf<N>` when copied,
      `autoPdf` when linked (so the notebook follows changes to the file). If a page fails to
      save, the notebook is deleted again and the import returns the error
    - Each page gets a sheet with its PDF page's proportions (`pdfPageSheets`), as wide as the
      importing screen held that page's way: its short side for an upright page, its long side for
      a wide one. The PDF is drawn, and rendered, at the sheet's width. The notebook's
      `defaultSheet`, for pages added later, is the first page's sheet. A page whose size can't be
      read, and a PDF notebook imported before sheets, stays an infinite canvas.
- Web link shared from another app (io/shared/)
    - The page is downloaded without cookies. A PDF is imported as such; of a web page, Readability4J finds the
      article (WebArticle.kt), and MuPDF lays it out as a PDF with a wide right margin for notes (ArticlePdf.kt),
      which is then imported as above
    - Not imported so: a page that needs a login, has no article (mostly as JavaScript builds it), or says in its
      metadata that it is not free to read (`isAccessibleForFree`), even if the text could be had. It opens in a
      WebView in the app instead (WebPageView.kt), with the reason. There its scripts run, the user can sign in with
      their own account, and "Import this page" makes the notebook
    - From that view only what can be seen is taken (assets/shared/shown-page.js): no text that is hidden, blurred,
      cut off, or out of reach as the page can't be scrolled, and nothing while something lies over the page. Sites
      often send the part for subscribers along and hide it. Images that need the sign-in are left out
    - The WebView keeps sign-ins until "Forget sign-ins". They are in no backup, and what pages write to the
      console is kept out of the log, which bug reports include. Google lets nobody sign in inside an app's WebView
    - Readability4J can drop short parts that are mostly links, such as entries of a list
    - MuPDF embeds its whole font for Chinese, Japanese and Korean if the article has any such character, which
      makes the file 20 MB

### Minimal interface for new importers
- Detect the format in ImportEngine.import and add a `handleImport…` function that creates the
  notebook and persists what the parser produces through the repositories.
- Prefer a streaming contract like XoppFile's, so a large file is never held in memory at once:

```kotlin
suspend fun importBook(
    uri: Uri,
    onPageCreated: suspend (Page) -> Unit,
    onStrokeBatch: suspend (List<Stroke>) -> Unit,
    onPageFinalized: suspend (pageId: String, images: List<Image>) -> Unit,
)
```

- For simple formats a whole page at a time is fine, as `importPdf` does with
  `savePageToDatabase: suspend (PageWithData) -> Unit` (`PageWithData` = page + strokes + images).
