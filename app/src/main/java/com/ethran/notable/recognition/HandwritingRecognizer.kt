package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Reads handwriting. To use another engine, implement this and bind it in [RecognitionModule]. */
interface HandwritingRecognizer {
    /** Whether this device can do it. If not, nothing about handwriting recognition is shown. */
    val isAvailable: Boolean

    /**
     * The text of a page's [strokes], from top to bottom, with a line break between lines; empty if there is none. Null
     * if the engine failed, which says nothing about the strokes. [language] is like `en_US`.
     */
    suspend fun recognize(strokes: List<Stroke>, language: String): String?

    /** Lets go of the engine until the next [recognize]. */
    suspend fun release()
}

@Module
@InstallIn(SingletonComponent::class)
interface RecognitionModule {
    @Binds
    fun recognizer(onyx: OnyxRecognizer): HandwritingRecognizer
}
