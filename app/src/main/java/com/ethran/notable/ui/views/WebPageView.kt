package com.ethran.notable.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.util.AndroidRuntimeException
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.io.shared.shownPage
import com.ethran.notable.navigation.DeepLinkResolver.Target
import com.ethran.notable.navigation.NavigationDestination
import com.ethran.notable.ui.viewmodels.WebPageViewModel

object WebPageDestination : NavigationDestination {
    override val route = "webPage"
    const val URL_ARG = "url"
    const val REASON_ARG = "reason"
    val routeWithArgs = "$route?$URL_ARG={$URL_ARG}&$REASON_ARG={$REASON_ARG}"

    fun createRoute(url: String, reason: String) =
        "$route?$URL_ARG=${Uri.encode(url)}&$REASON_ARG=${Uri.encode(reason)}"
}

/**
 * A web page that Notable could not read by itself, for [reason]. Here its scripts run and the user can sign in, and
 * then import what it shows.
 */
@Composable
fun WebPageScreen(
    url: String,
    reason: String,
    onClose: () -> Unit,
    onImport: (Target.Editor) -> Unit,
    viewModel: WebPageViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Whose page it is must be plain to see where a password is typed.
    var site by remember { mutableStateOf(siteOf(url)) }
    var hasCrashed by remember { mutableStateOf(false) }
    val webView = remember { createWebView(context, onSite = { site = it }, onCrash = { hasCrashed = true }) }
    val shown = webView.takeUnless { hasCrashed }
    val currentOnImport by rememberUpdatedState(onImport)

    LaunchedEffect(uiState.imported) { uiState.imported?.let(currentOnImport) }
    BackHandler { if (shown?.canGoBack() == true) shown.goBack() else onClose() }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.web_page_close)) }
            Text(site, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.h6)
            TextButton(onClick = { shown?.let(::forgetSignIns) }, enabled = shown != null) {
                Text(stringResource(R.string.web_page_forget))
            }
            Button(
                onClick = { shown?.let { view -> viewModel.importPage(view.url ?: url, view::shownPage) } },
                enabled = shown != null && !uiState.isImporting,
            ) { Text(stringResource(R.string.web_page_import)) }
        }
        Text(
            when {
                shown == null -> stringResource(R.string.web_page_unavailable)
                else -> uiState.message ?: "$reason. ${stringResource(R.string.web_page_hint)}"
            },
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        )
        Divider()
        if (shown != null) {
            AndroidView(
                factory = { shown.apply { loadUrl(url.toHttps()) } },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                onRelease = { it.destroy() },
            )
        }
    }
}

private fun siteOf(url: String?): String = Uri.parse(url.orEmpty()).host.orEmpty()

/** Android allows apps no unencrypted connections. */
private fun String.toHttps() = replace(Regex("^http:", RegexOption.IGNORE_CASE), "https:")

private fun forgetSignIns(view: WebView) {
    CookieManager.getInstance().removeAllCookies { view.reload() }
    WebStorage.getInstance().deleteAllData()
    view.clearCache(true)
}

/** Null if the system's WebView is missing or being updated. */
@SuppressLint("SetJavaScriptEnabled") // Pages need it, and get no way into the app.
private fun createWebView(context: Context, onSite: (String) -> Unit, onCrash: () -> Unit): WebView? = try {
    WebView(context).apply {
        // Without it, a page counts as having no height that a part of it could fill.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            // Web pages only: a page must not start other apps, or Notable's own links.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme?.lowercase() !in setOf("https", "http")

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onSite(siteOf(url))

            // Otherwise the system ends the whole app.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onCrash()
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            // True keeps it out of the system's log, which bug reports include: it can hold private addresses.
            override fun onConsoleMessage(message: ConsoleMessage): Boolean = true
        }
    }
} catch (_: AndroidRuntimeException) {
    null
}
