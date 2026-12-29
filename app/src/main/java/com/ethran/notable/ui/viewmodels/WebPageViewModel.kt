package com.ethran.notable.ui.viewmodels

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ethran.notable.R
import com.ethran.notable.di.IoDispatcher
import com.ethran.notable.io.shared.SHOWN_PAGE_SCRIPT
import com.ethran.notable.io.shared.SharedContent
import com.ethran.notable.io.shared.SharedImporter
import com.ethran.notable.navigation.DeepLinkResolver.Target
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** [message] is about the last try to import, and [imported] what came of it. */
data class WebPageUiState(
    val isImporting: Boolean = false,
    val message: String? = null,
    val imported: Target.Editor? = null,
)

/** Imports the page that the user has open in the app. */
@HiltViewModel
class WebPageViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val importer: SharedImporter,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {
    private val _uiState = MutableStateFlow(WebPageUiState())
    val uiState: StateFlow<WebPageUiState> = _uiState.asStateFlow()

    /** [read] runs a script on the page at [url], and returns the HTML it finds. */
    fun importPage(url: String, read: suspend (script: String) -> String?) {
        if (_uiState.value.isImporting) return
        _uiState.value = WebPageUiState(isImporting = true, message = context.getString(R.string.shared_importing))
        val _ = viewModelScope.launch {
            val script = withContext(ioDispatcher) { context.assets.open(SHOWN_PAGE_SCRIPT).bufferedReader().use { it.readText() } }
            val html = read(script)
            val target = if (html == null) Target.Failed(context.getString(R.string.web_page_covered))
            else importer.import(SharedContent.ShownPage(url, html))
            _uiState.update {
                WebPageUiState(message = (target as? Target.Failed)?.message, imported = target as? Target.Editor)
            }
        }
    }
}
