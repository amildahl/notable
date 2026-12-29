package com.ethran.notable.diagram

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ethran.notable.R
import com.ethran.notable.data.db.Image
import com.ethran.notable.data.ensureImagesFolder
import com.ethran.notable.editor.SelectionController
import com.ethran.notable.io.saveNamedByContent
import com.ethran.notable.ui.SnackConf
import com.ethran.notable.ui.SnackDispatcher
import com.ethran.notable.utils.AppResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max

/** Where the user is in cleaning up a sketch. */
sealed interface CleanUpState {
    data object Closed : CleanUpState

    /** Asks whether [sketch] may be sent. */
    class Asking(val sketch: Bitmap) : CleanUpState
    data object Working : CleanUpState
    class Ready(val diagram: Diagram) : CleanUpState

    /** [sketch] can be sent again, if there is one. */
    class Failed(val message: String, val sketch: Bitmap?) : CleanUpState
}

/** Claude makes no use of more, and handwriting is legible with less. */
private const val MAX_SENT_SIDE = 2000

@HiltViewModel
class DiagramViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val cleaner: SketchCleaner,
    private val sources: DiagramSources,
    private val snackDispatcher: SnackDispatcher,
) : ViewModel() {
    private val log = ShipBook.getLogger("DiagramViewModel")
    private val _state = MutableStateFlow<CleanUpState>(CleanUpState.Closed)
    val state: StateFlow<CleanUpState> = _state.asStateFlow()

    private var work: Job? = null

    /** Nothing is sent before [send]. */
    fun ask(sketch: Bitmap) {
        _state.value = CleanUpState.Asking(sketch)
    }

    fun send(sketch: Bitmap) {
        _state.value = CleanUpState.Working
        work = viewModelScope.launch {
            val picture = withContext(Dispatchers.Default) { toPng(sketch) }
            _state.value = when (val result = cleaner.clean(picture)) {
                is AppResult.Success -> CleanUpState.Ready(result.data)
                is AppResult.Error -> CleanUpState.Failed(result.error.userMessage, sketch)
            }
        }
    }

    /** Ends a request that is under way. The page is as it was. */
    fun close() {
        work?.cancel()
        _state.value = CleanUpState.Closed
    }

    /** Puts [diagram] beside the sketch, which is still selected. */
    fun insert(diagram: Diagram, selection: SelectionController) {
        val place = selection.placeForDiagram(diagram) ?: return close()
        _state.value = CleanUpState.Closed
        val pageId = selection.page.currentPageId
        work = viewModelScope.launch {
            try {
                val image = Image(
                    id = UUID.randomUUID().toString(), x = place.left, y = place.top,
                    width = place.width(), height = place.height(), pageId = pageId,
                    uri = withContext(Dispatchers.IO) { save(diagram.picture) },
                )
                sources.add(image.id, pageId, diagram.mermaid)
                selection.openBesideSketch(image)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e("Could not insert a diagram: ${e.message}", e)
                _state.value = CleanUpState.Failed("Could not save the diagram: ${e.message}", sketch = null)
            }
        }
    }

    fun sourceOf(imageId: String): String? = sources.of(imageId)

    fun showCopied() =
        snackDispatcher.showOrUpdateSnack(SnackConf(text = context.getString(R.string.diagram_source_copied), duration = 1500))

    private fun save(picture: Bitmap): String {
        val png = ByteArrayOutputStream().also { val _ = picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return saveNamedByContent(png.toByteArray().inputStream(), "diagram.png", ensureImagesFolder()).toUri().toString()
    }

    /** On white: a selection's picture is transparent between the strokes. */
    private fun toPng(sketch: Bitmap): ByteArray {
        val by = (MAX_SENT_SIDE.toFloat() / max(sketch.width, sketch.height)).coerceAtMost(1f)
        val scaled = if (by == 1f) sketch else
            sketch.scale(max(1, (sketch.width * by).toInt()), max(1, (sketch.height * by).toInt()))
        val opaque = createBitmap(scaled.width, scaled.height)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(scaled, 0f, 0f, null)
        }
        return ByteArrayOutputStream().also { val _ = opaque.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
