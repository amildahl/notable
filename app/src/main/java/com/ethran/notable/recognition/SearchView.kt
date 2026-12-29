package com.ethran.notable.recognition

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalTextStyle
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ethran.notable.R
import com.ethran.notable.navigation.NavigationDestination
import com.ethran.notable.ui.noRippleClickable
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowLeft

object SearchDestination : NavigationDestination {
    override val route = "search"
}

/** Finds pages by their handwriting. */
@Composable
fun SearchView(
    onBack: () -> Unit,
    onOpenPage: (pageId: String, bookId: String?) -> Unit,
    viewModel: RecognitionViewModel = hiltViewModel(),
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val matches by viewModel.matches.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { val _ = focus.requestFocus() }

    Column(Modifier.fillMaxSize().padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(FeatherIcons.ArrowLeft, contentDescription = stringResource(R.string.search_back))
            }
            BasicTextField(
                value = query,
                onValueChange = viewModel::setQuery,
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(fontSize = 20.sp),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .border(1.dp, Color.Black)
                    .padding(12.dp),
                decorationBox = { field ->
                    if (query.isEmpty()) Text(stringResource(R.string.search_handwriting), color = Color.DarkGray)
                    field()
                },
            )
        }
        val found = matches ?: return@Column
        if (found.isEmpty()) Text(stringResource(R.string.search_no_matches), Modifier.padding(12.dp))
        LazyColumn {
            items(found, key = { it.pageId }) { Match(it, onClick = { onOpenPage(it.pageId, it.bookId) }) }
        }
    }
}

@Composable
private fun Match(match: PageMatch, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .noRippleClickable(onClick = onClick)
            .border(0.5.dp, Color.Black)
            .padding(12.dp)
    ) {
        val book = match.bookTitle
        Text(
            text = if (book == null) stringResource(R.string.search_quick_page)
            else stringResource(R.string.search_book_page, book, match.pageNumber ?: 0),
            fontWeight = FontWeight.Bold,
        )
        Text(match.snippet)
    }
}
