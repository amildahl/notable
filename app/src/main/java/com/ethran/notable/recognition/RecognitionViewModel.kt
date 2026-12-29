package com.ethran.notable.recognition

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

/** Typing pauses this long before a search: each result list is a screen refresh. */
private val TYPING_PAUSE = 400.milliseconds

/** For the settings of handwriting recognition and the search in what it read. */
@HiltViewModel
class RecognitionViewModel @Inject constructor(
    recognizer: HandwritingRecognizer,
    updater: PageTextUpdater,
    private val search: PageSearch,
) : ViewModel() {
    val isAvailable: Boolean = recognizer.isAvailable

    val reading: StateFlow<ReadingState> = updater.state

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** Null while there is nothing to search for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val matches: StateFlow<List<PageMatch>?> = _query.mapLatest { text ->
        if (text.isBlank()) return@mapLatest null
        delay(TYPING_PAUSE)
        search.find(text)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setQuery(text: String) {
        _query.value = text
    }
}
