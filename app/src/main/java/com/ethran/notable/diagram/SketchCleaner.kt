package com.ethran.notable.diagram

import android.graphics.Bitmap
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** A drawn diagram and its Mermaid source. */
class Diagram(val mermaid: String, val picture: Bitmap)

private const val TRIES = 2

/** Makes a clean diagram of a sketch. Source that can't be drawn goes back once, with the error, to be corrected. */
class SketchCleaner @Inject constructor(
    private val reader: DiagramReader,
    private val renderer: DiagramRenderer,
) {
    /** [sketch] is a PNG file. */
    suspend fun clean(sketch: ByteArray): AppResult<Diagram, DomainError> {
        var rejected: RejectedDiagram? = null
        repeat(TRIES) {
            val mermaid = when (val answer = reader.read(sketch, rejected)) {
                is AppResult.Error -> return answer
                is AppResult.Success -> answer.data
            }
            when (val rendering = renderer.render(mermaid)) {
                is AppResult.Error -> return rendering
                is AppResult.Success -> when (val drawn = rendering.data) {
                    is Rendering.Drawn -> return AppResult.Success(Diagram(mermaid, drawn.picture))
                    is Rendering.Invalid -> rejected = RejectedDiagram(mermaid, drawn.reason)
                }
            }
        }
        val reason = rejected?.reason?.lineSequence()?.firstOrNull().orEmpty()
        return AppResult.Error(DomainError.UnexpectedState("Claude's answer is not valid Mermaid, twice. $reason".trim()))
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface DiagramModule {
    @Binds
    fun reader(claude: ClaudeDiagramReader): DiagramReader

    @Binds
    fun renderer(mermaid: MermaidRenderer): DiagramRenderer
}
