package com.ethran.notable.editor

import androidx.annotation.MainThread
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import com.ethran.notable.data.db.Image
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.personal.ContentCopies
import com.ethran.notable.editor.blocks.InkBlocks
import com.ethran.notable.editor.canvas.CanvasEventBus
import com.ethran.notable.editor.state.ClipboardContent
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.editor.state.Operation
import com.ethran.notable.editor.state.PlacementMode
import com.ethran.notable.editor.state.Selection
import com.ethran.notable.editor.state.SelectionState
import com.ethran.notable.editor.utils.StrokeTurn
import com.ethran.notable.editor.utils.imageBoundsInt
import com.ethran.notable.editor.utils.offsetImage
import com.ethran.notable.editor.utils.offsetStroke
import com.ethran.notable.editor.utils.pictureScale
import com.ethran.notable.editor.utils.selectionBitmap
import com.ethran.notable.editor.utils.selectionBounds
import com.ethran.notable.editor.utils.sizeAt
import com.ethran.notable.editor.utils.turnStroke
import com.ethran.notable.io.copyBitmapToClipboard
import com.ethran.notable.io.shareBitmap
import com.ethran.notable.utils.checkMainThread
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Date
import java.util.UUID

private val log = ShipBook.getLogger("SelectionController")

/** How far beside the original a duplicate is shown, in page pixels. */
private const val DUPLICATE_SHIFT = 50

/** What the user does to the open selection, on its picture or with its buttons. */
sealed interface SelectionAction {
    /** A drag begins with the finger at [fingerY] on the screen. */
    data class StartDrag(val fingerY: Float) : SelectionAction

    /** One step of a drag, in screen pixels, which takes the finger to [fingerY] on the screen. */
    data class Drag(val by: Offset, val fingerY: Float) : SelectionAction

    /** The finger lifted, or the drag was called off. */
    data object EndDrag : SelectionAction
    data object PutDown : SelectionAction
    data object Share : SelectionAction
    data object Delete : SelectionAction
    data class Resize(val percent: Int) : SelectionAction
    data class Turn(val turn: StrokeTurn) : SelectionAction
    data object Cut : SelectionAction
    data object Copy : SelectionAction
    data object Duplicate : SelectionAction

    /** Makes the strokes an ink block, or, if they are one, separate strokes again. */
    data object ToggleBlock : SelectionAction
}

/**
 * Everything that is done to a selection: opens one on the shown page, changes it, and writes it back to the page as
 * one undo step. [state] holds it for the UI.
 */
@MainThread
class SelectionController(
    private val scope: CoroutineScope,
    val page: PageView,
    private val history: History,
    private val viewModel: EditorViewModel,
    private val clipboardStore: ClipboardStore,
    /** Moves the page's content by some screen pixels, and returns how far it did move. */
    scrollPage: suspend (Offset) -> Offset,
) {
    val state: SelectionState = viewModel.selectionState

    private val autoScroll = SelectionAutoScroll(
        scope, page, scrollPage,
        // The page went one way under the finger, so on the page the selection goes the other way.
        onScrolled = { moveBy(-it) },
        showPage = { CanvasEventBus.refreshUiImmediately.emit(Unit) },
    )

    // The open selection's displacement in screen pixels: rounding every step to page pixels would add up.
    private var screenDisplacement = Offset.Zero

    fun onAction(action: SelectionAction) {
        when (action) {
            is SelectionAction.StartDrag -> {
                screenDisplacement = page.applyZoom(state.selection?.displacement ?: IntOffset.Zero).toOffset()
                autoScroll.start(action.fingerY)
            }

            is SelectionAction.Drag -> {
                moveBy(action.by)
                autoScroll.onFingerAt(action.fingerY)
            }

            SelectionAction.EndDrag -> autoScroll.stop()

            SelectionAction.PutDown -> drop()
            SelectionAction.Share -> state.selection?.let { shareBitmap(page.context, it.picture) }
            SelectionAction.Delete -> delete()
            is SelectionAction.Resize -> resize(action.percent)
            is SelectionAction.Turn -> turn(action.turn)
            SelectionAction.Cut -> {
                copyToClipboard()
                delete()
                viewModel.showHint("Content cut to clipboard")
            }

            SelectionAction.Copy -> copyToClipboard()
            SelectionAction.Duplicate -> duplicate()
            SelectionAction.ToggleBlock -> toggleBlock()
        }
    }

    /** Moves the open selection over its page by [step] screen pixels. */
    private fun moveBy(step: Offset) {
        screenDisplacement += step
        state.update { it.copy(displacement = page.removeZoom(screenDisplacement.round())) }
    }

    /** Whether another page is opening. A selection made now would be lost with the page still shown. */
    private val isPageLeaving: Boolean
        get() = viewModel.pageRequest.value.let { it != null && it.pageId != page.currentPageId }

    /** Selects [images] and [strokes], unless another page is opening. What is selected now is put down. */
    fun select(images: List<Image>, strokes: List<Stroke>, mode: PlacementMode = PlacementMode.Move) {
        log.v("select: images=${images.size}, strokes=${strokes.size}, mode=$mode")
        if (isPageLeaving) return
        val bounds = selectionBounds(images, strokes)
        open(Selection(images, strokes, mode, bounds, selectionBitmap(page, bounds, images, strokes)))
        page.drawAreaPageCoordinates(bounds)
        refreshPage()
    }

    /** Puts the open selection down where it is. Returns whether there was one. */
    @IgnorableReturnValue
    fun drop(): Boolean {
        autoScroll.stop()
        val selection = state.selection ?: return false
        state.returnInk()
        write(selection)
        state.reset()
        refreshIfPenStaysOff()
        return true
    }

    fun paste() {
        if (isPageLeaving || !page.pageReady) {
            viewModel.showHint("The page is still loading")
            return
        }
        val (strokes, images) = clipboardStore.get() ?: return
        val now = Date()
        val scroll = page.scroll
        val pageId = page.currentPageId
        // What is pasted is a copy, so it gets new ids.
        val newImages = images.map {
            it.copy(
                id = newId(), x = it.x + scroll.x.toInt(), y = it.y + scroll.y.toInt(),
                createdAt = now, pageId = pageId,
            )
        }
        val newStrokes = strokes.map { offsetStroke(it, scroll).copy(id = newId(), createdAt = now, pageId = pageId) }
        reportCopies(images, strokes, newImages, newStrokes)
        select(newImages, newStrokes, PlacementMode.Paste)
        viewModel.showHint("Pasted content from clipboard")
    }

    /** Draws the picture again if it would have another size at the page's zoom. */
    fun redrawPictureForZoom() {
        val selection = state.selection ?: return
        val size = selection.bounds.sizeAt(pictureScale(selection.bounds, page.zoom))
        if (size == IntSize(selection.picture.width, selection.picture.height)) return
        state.update { it.withPictureRedrawn() }
    }

    private fun delete() {
        checkMainThread("SelectionController.delete")
        autoScroll.stop()
        val selection = state.selection ?: return
        // Undo brings a moved or resized selection back as it was, a copy or paste where it was shown.
        val isMove = selection.mode == PlacementMode.Move
        val undo = mutableListOf<Operation>()
        if (selection.images.isNotEmpty()) {
            page.removeImages(selection.images.map { it.id })
            undo += Operation.AddImage(if (isMove) selection.originalImages else selection.movedImages())
        }
        if (selection.strokes.isNotEmpty()) {
            page.removeStrokes(selection.strokes.map { it.id })
            undo += Operation.AddStroke(if (isMove) selection.originalStrokes else selection.movedStrokes())
        }
        history.addOperationsToHistory(page.currentPageId, undo)
        state.reset()
        refreshIfPenStaysOff()
    }

    private fun resize(percent: Int) {
        val selection = state.selection?.takeIf { it.isResizable } ?: return
        val image = selection.images.single().let {
            it.copy(height = it.height + it.height * percent / 100, width = it.width + it.width * percent / 100)
        }
        // It grows and shrinks around its middle: moved back by half the size change.
        val back = IntOffset(image.width * percent / 200, image.height * percent / 200)
        val resized = selection.copy(
            images = listOf(image),
            bounds = imageBoundsInt(listOf(image)),
            displacement = selection.displacement - back,
        )
        showChanged(resized, hintIfTooLarge = "Image is too large to resize.")
    }

    /** Turns the strokes around the middle of the selection. */
    private fun turn(turn: StrokeTurn) {
        val selection = state.selection?.takeIf { it.isTurnable } ?: return
        val middle = selection.bounds
        val strokes = selection.strokes.map { turnStroke(it, turn, middle.exactCenterX(), middle.exactCenterY()) }
        val turned = selection.copy(strokes = strokes, bounds = selectionBounds(emptyList(), strokes))
        showChanged(turned, hintIfTooLarge = "The selection is too large to turn.")
    }

    /** Shows [changed], the open selection with other content, unless there is no memory for its picture. */
    private fun showChanged(changed: Selection, hintIfTooLarge: String) {
        val redrawn = try {
            changed.withPictureRedrawn()
        } catch (e: OutOfMemoryError) {
            log.e("No memory for the changed selection's picture", e)
            viewModel.showHint(hintIfTooLarge, durationMs = 3000)
            return
        }
        state.update { redrawn }
        refreshPage()
    }

    private fun duplicate() {
        val selection = state.selection ?: return
        val now = Date()
        val images = selection.images.map { it.copy(id = newId(), createdAt = now) }
        val strokes = selection.strokes.map { it.copy(id = newId(), createdAt = now) }
        reportCopies(selection.images, selection.strokes, images, strokes)
        open(
            selection.copy(
                images = images,
                strokes = strokes,
                mode = PlacementMode.Paste,
                displacement = selection.displacement + IntOffset(DUPLICATE_SHIFT, DUPLICATE_SHIFT),
            )
        )
        refreshPage()
    }

    private fun toggleBlock() {
        val strokes = state.selection?.strokes?.takeIf { it.isNotEmpty() } ?: return
        val ids = strokes.map { it.id }
        val isBlock = InkBlocks.commonBlock(strokes) != null
        val undo = if (isBlock) InkBlocks.ungroup(page.currentPageId, ids) else InkBlocks.group(page.currentPageId, ids)
        history.addOperationsToHistory(page.currentPageId, listOf(undo))
        viewModel.showHint(if (isBlock) "Ungrouped" else "Grouped: hold a finger on it to select it all")
    }

    private fun copyToClipboard() {
        val selection = state.selection ?: return
        val scroll = page.scroll
        copyBitmapToClipboard(page.context, selection.picture)
        clipboardStore.set(
            ClipboardContent(
                strokes = selection.strokes.map { offsetStroke(it, -scroll) },
                images = selection.images.map { it.copy(x = it.x - scroll.x.toInt(), y = it.y - scroll.y.toInt()) },
            )
        )
    }

    /** Opens [new]. The selection open before is put down where it is; the screen stays on fast refresh. */
    private fun open(new: Selection) {
        autoScroll.stop()
        val before = state.selection
        // First, so that the page is drawn with the ink of the one before and without the new one's.
        state.open(new)
        before?.let { write(it) }
    }

    /** Writes [selection] to the page where it is now, as one undo step. The page must draw its ink again by then. */
    private fun write(selection: Selection) {
        checkMainThread("SelectionController.write")
        val isMove = selection.mode == PlacementMode.Move
        val isChanged = !isMove || selection.displacement != IntOffset.Zero ||
            selection.strokes != selection.originalStrokes || selection.images != selection.originalImages
        if (isChanged) {
            val undo = mutableListOf<Operation>()
            val strokes = selection.movedStrokes()
            // A move updates what is stored, in place. Deleting and adding it again could run in the wrong order.
            if (strokes.isNotEmpty()) undo += if (isMove) {
                page.updateStrokes(strokes)
                Operation.UpdateStroke(selection.originalStrokes)
            } else {
                page.addStrokes(strokes)
                Operation.DeleteStroke(strokes.map { it.id })
            }
            val images = selection.movedImages()
            if (images.isNotEmpty()) undo += if (isMove) {
                page.updateImages(images)
                Operation.UpdateImage(selection.originalImages)
            } else {
                page.addImage(images)
                Operation.DeleteImage(images.map { it.id })
            }
            history.addOperationsToHistory(page.currentPageId, undo)
        }
        page.drawAreaPageCoordinates(selection.movedBounds)
    }

    private fun Selection.movedStrokes() = strokes.map { offsetStroke(it, displacement.toOffset()) }

    private fun Selection.movedImages() = images.map { offsetImage(it, displacement.toOffset()) }

    /** The same selection with its picture drawn again: after its content changed, or for another zoom. */
    private fun Selection.withPictureRedrawn() = copy(picture = selectionBitmap(page, bounds, images, strokes))

    private fun newId() = UUID.randomUUID().toString()

    private fun reportCopies(images: List<Image>, strokes: List<Stroke>, newImages: List<Image>, newStrokes: List<Stroke>) {
        val ids = images.map { it.id }.zip(newImages.map { it.id }) + strokes.map { it.id }.zip(newStrokes.map { it.id })
        ContentCopies.report(page.currentPageId, ids, ContentCopies.Kind.COPY)
    }

    /**
     * Shows the page once a selection is gone. If the pen may draw again, the canvas shows the page as it turns it on:
     * another refresh then would turn it off again until the screen has settled.
     */
    private fun refreshIfPenStaysOff() {
        if (!viewModel.toolbarState.value.isDrawing) refreshPage()
    }

    private fun refreshPage() {
        scope.launch { CanvasEventBus.refreshUi.emit(Unit) }
    }
}
