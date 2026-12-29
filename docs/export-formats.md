# Export formats

Entry point: [ExportEngine](../app/src/main/java/com/ethran/notable/io/ExportEngine.kt).
Put each new format in its own helper file. Include your name and contact details in a comment
at the top. You're responsible for maintaining the format.

Overview
- Entrypoint: ExportEngine.export(target, format, options) — returns a message for the snackbar.
  It first flushes pending editor edits to the database (`PageSaver.saveAll()`), since exporters
  read pages from the DB; if that fails the export is cancelled.
- Callers: the editor menu (page: PDF/PNG/JPEG/XOPP; book: PDF/PNG/XOPP, and
  ink into its PDF for a notebook made from one) and the notebook dialog (book: PDF/XOPP).
- Linked export: a notebook with `linkedExternalUri` set (notebook dialog) is written as XOPP to that
  location every time the editor closes (`exportToLinkedFileAsync`, overwrite on).
- Targets:
    - Book(bookId): all pages of a notebook
    - Page(pageId): a single page
- Options (ExportOptions):
    - targetFolderUri: destination directory (SAF or file://)
    - overwrite: best-effort replacement of existing files (currently **not working** - replaces all the files.)
    - fileName: base name override (extension added automatically)

Page size, for every format (`exportSize`)
- Rotating the device must leave the export unchanged. Omit editor-only guides
  such as margin and pagination lines.
- A page with a sheet exports as exactly its sheet. In PDF and images, what lies beside it (ink
  in the margins) is left out, unless **Show ink beside the page in PDF exports** is on: a PDF page
  then grows around the sheet to hold it all, the sheet staying as large. A .xopp keeps editable ink beside the sheet, off the page.
  A linked notebook's .xopp is written this way on close.
- An infinite page expands to fit its content. Its minimum width is the screen's short side
  and its minimum height is the long side. Wide content makes a wider page without clipping ink.
- PDF and .xopp scale that width to A4's (`exportScale`).
- .xopp import makes infinite pages, scaling A4's width to this screen's short side. A page that
  was wider than that when exported (a sheet held sideways, wide ink, another device's page) comes
  back narrowed to this screen, not at its own size.

Currently supported formats
Core (Maintainer: @Ethran)
- PDF
    - Book: multi-page; pagination via GlobalAppSettings.current.paginatePdf
    - Page: single page (or paginated)
    - A page with a sheet is one PDF page of the sheet's proportions, paginated or not
      (`onePdfPage`). An infinite page is cut into the A4 pages its content needs with pagination
      (`a4PdfPages`), or is one PDF page of its export size without it
- PNG
    - Book: <file>-p1.png, <file>-p2.png, …
    - Page: single PNG, the page's export size
- JPEG
    - Same as PNG
- Ink into a copy of the notebook's PDF (`INKED_PDF`, PdfInkExporter.kt)
    - Book only, and only one with pages that show a PDF. The copy is a new file, `<title> with ink.pdf`; the
      PDF itself is only read. Its content is kept as it is, so its text can still be selected and searched
    - Each stroke is an ink annotation. A fountain, brush or calligraphy pen keeps its
      varying width, as shapes in the annotation's appearance (PdfStrokeShape.kt). A reader that draws the
      line anew, and a device without an ARM processor, use one width: the average. So do the charcoal pens,
      whose texture is not kept
    - Left out: images, and the ink of pages that don't show that PDF (the message says how many). Ink beside
      the sheet is in the file, but lies outside the PDF page
- XOPP (Xournal++)
    - Book/Page: gzipped XML via XoppFile.writeToXoppStream
    - Includes tools, colors, pressure-derived widths; images embedded as base64
    - Each page is A4 wide and as tall as its sheet or content. Images and strokes with at
      least two points are kept, even beside the sheet. Single-point dots are skipped.

### Obsidian (io/obsidian/)
Not an `ExportFormat`: `ExportEngine.exportToObsidian` writes to the folder chosen in the settings, a vault or any
folder of Markdown notes. `exportToObsidianOnClose` does it for a notebook being closed, if turned on.
- A page or notebook is one note, with the properties `created`, `updated` and `source`, its `notable://` link. Each
  page is its recognized text (if handwriting recognition is on), the Mermaid source of its diagrams, and its image,
  `attachments/notable-<page id>.png`.
- An export finds its note by `source` among the notes directly in the folder, so note and notebook can be renamed. A
  note moved to a subfolder is not found, and a new one is made.
- Only what lies between the two `%% notable: … %%` marks and the three properties is replaced. If the marks were
  removed, the export is added below.
- On closing, only the images of changed pages are drawn again. Images of deleted pages are left in the folder.

### Minimal interface for new exporters
- For XOPP, `ExportEngine` passes an `ExportTarget` and an output stream to
  [XoppFile](../app/src/main/java/com/ethran/notable/io/XoppFile.kt). The writer loads the
  book and page data from repositories. Moving those reads into `ExportEngine` is a future change.
- Follow the current writer signature:

```kotlin
// Write the entire file into the provided OutputStream.
// Do not close 'output'; the caller manages it.
suspend fun writeToMyFormatStream(target: ExportTarget, output: OutputStream)
```

- Wire it in ExportEngine.export:
    - Add an enum value to ExportFormat
    - In export(), dispatch to a handler that calls:
```kotlin
// Inside ExportEngine
saveStream(
    folderUri = folderUri,
    fileName = baseFileName,
    extension = "<ext>",
    mimeType = "<mime>",
    overwrite = options.overwrite
) { out -> MyFormatExport(context).writeToMyFormatStream(target, out) }
```

- For per-page image-like formats, mirror exportAsImages behavior (file naming: <base>-pN.<ext>)

### Default file naming and folders
- Default location: Documents/notable/<subfolder>
    - Subfolder (createSubfolderName):
        - Book (PDF/XOPP): book hierarchy (no extra book folder)
        - Book (PNG/JPEG): hierarchy + book title folder
        - Page in a book: hierarchy + book title folder
        - Quick page: page’s hierarchy
- File name (createFileName):
    - Book: BookTitle
    - Page in a book: BookTitle-p<PageNumber> (or “p_” if unknown)
    - Quick page: quickpage-<timestamp>

Rendering and pagination depend on `GlobalAppSettings`.
