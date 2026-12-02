@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import cn.campus.library.data.Book
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.Loan
import cn.campus.library.data.Page
import cn.campus.library.data.readableError
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal val PagePadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp)
internal val LocalFeedback = compositionLocalOf<SnackbarHostState> { error("SnackbarHostState missing") }

@Composable
internal fun <T> resource(key: String? = null, initial: T? = null, load: suspend () -> T): ResourceModel<T> =
    viewModel(key = key, factory = viewModelFactory { initializer { ResourceModel(initial, load) } })

@Composable
internal fun <F, T> pager(initial: F, key: String? = null, load: suspend (F, Int) -> Page<T>): PageModel<F, T> =
    viewModel(key = key, factory = viewModelFactory { initializer { PageModel(initial, load) } })

@Composable
internal fun RefreshOnMutation(repository: LibraryRepository, refresh: () -> Unit) {
    val version by repository.changes.collectAsStateWithLifecycle()
    var seen by rememberSaveable { mutableIntStateOf(version) }
    LaunchedEffect(version) {
        if (version != seen) {
            seen = version
            refresh()
        }
    }
}

internal class Action(private val scope: CoroutineScope, private val feedback: SnackbarHostState) {
    var running by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun start(message: String? = null, block: suspend () -> Unit) {
        if (running) return
        error = null
        running = true
        scope.launch {
            try {
                block()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = readableError(failure)
            } finally { running = false }
            if (message != null && error == null) feedback.showSnackbar(message)
        }
    }

    fun reset() { error = null }
}

@Composable
internal fun rememberAction(): Action {
    val scope = rememberCoroutineScope()
    val feedback = LocalFeedback.current
    return remember(scope, feedback) { Action(scope, feedback) }
}

@Composable
internal fun SectionTitle(title: String, actionLabel: String? = null, action: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold)
        if (actionLabel != null) TextButton(onClick = action) { Text(actionLabel) }
    }
}

@Composable
internal fun EmptyPanel(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 44.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge)
        if (action != null) Button(onClick = onAction) { Text(action) }
    }
}

@Composable
internal fun ErrorLine(message: String, retry: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium)
        if (retry != null) TextButton(onClick = retry) { Text("重试") }
    }
}

@Composable
internal fun LoadingPanel() {
    Box(Modifier.fillMaxWidth().heightIn(min = 140.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
    }
}

@Composable
internal fun <T> ResourceList(
    model: ResourceModel<T>,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PagePadding,
    content: LazyListScope.(T) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    PullToRefreshBox(isRefreshing = state.loading && state.data != null, onRefresh = { model.refresh() },
        modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val data = state.data
            val error = state.error
            if (data == null) {
                item {
                    if (error != null) EmptyPanel(error, "重试") { model.refresh() } else LoadingPanel()
                }
            } else {
                if (error != null) item { ErrorLine(error) { model.refresh() } }
                content(data)
            }
        }
    }
}

@Composable
internal fun <F, T> PageList(
    model: PageModel<F, T>, empty: String, modifier: Modifier = Modifier,
    key: (T) -> Any, emptyAction: String? = null, onEmptyAction: () -> Unit = {},
    itemContent: @Composable (T) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val rows = state.items.distinctBy(key)
    PullToRefreshBox(isRefreshing = state.loading && state.page > 0, onRefresh = { model.refresh() },
        modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val error = state.error
            if (rows.isEmpty()) {
                item {
                    when {
                        state.loading -> LoadingPanel()
                        error != null -> EmptyPanel(error, "重试") { model.refresh() }
                        else -> EmptyPanel(empty, emptyAction, onEmptyAction)
                    }
                }
            } else {
                if (error != null) item { ErrorLine(error) { model.refresh() } }
                items(rows.size, key = { key(rows[it]) }) { itemContent(rows[it]) }
                if (state.hasMore) item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        when {
                            state.appending -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                            state.appendError != null -> ErrorLine(state.appendError!!, model::more)
                            else -> TextButton(onClick = model::more) { Text("加载更多") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Confirm(title: String, description: String, label: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(description) },
        confirmButton = { Button(onClick = confirm) { Text(label) } },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

private data class CoverInk(val paper: Color, val ink: Color, val pattern: Color)
private val covers = listOf(
    CoverInk(Color(0xFFDAE2C9), Color(0xFF273D31), Color(0xFF567054)),
    CoverInk(Color(0xFFF0D7C5), Color(0xFF542D2B), Color(0xFFAB6C62)),
    CoverInk(Color(0xFFF2E4B9), Color(0xFF40371F), Color(0xFFAC8553)),
    CoverInk(Color(0xFFC9D9E3), Color(0xFF1C3747), Color(0xFF658AA1)),
    CoverInk(Color(0xFFD9D1E8), Color(0xFF382E4E), Color(0xFF81719D)),
    CoverInk(Color(0xFFEDD7AD), Color(0xFF523A26), Color(0xFFB7804E)),
    CoverInk(Color(0xFFCFDFD9), Color(0xFF213B39), Color(0xFF628F85)),
)

@Composable
internal fun BookCover(book: Book, modifier: Modifier = Modifier) {
    val variant = (book.id.hashCode() and Int.MAX_VALUE) % covers.size
    val palette = covers[variant]
    val shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 10.dp, bottomEnd = 10.dp)
    BoxWithConstraints(modifier.clip(shape).background(palette.paper).clearAndSetSemantics {}) {
        val small = maxWidth < 74.dp
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(palette.ink.copy(alpha = 0.13f), size = Size(w * .079f, h))
            val stroke = (w * .014f).coerceAtLeast(1f)
            for (index in 0..3) {
                val inset = w * (.13f * index)
                if (variant % 2 == 0) {
                    drawArc(palette.pattern.copy(alpha = .65f), 175f, 220f, false,
                        topLeft = Offset(w * .26f + inset / 2, h * .61f + inset / 2),
                        size = Size(w * 1.14f - inset, w * 1.14f - inset), style = Stroke(stroke))
                } else {
                    drawLine(palette.pattern.copy(alpha = .6f),
                        Offset(w * .11f + inset, h * .95f), Offset(w * .97f, h * .58f + inset * .55f), stroke)
                }
            }
        }
        Column(Modifier.padding(start = if (small) 9.dp else 15.dp, end = 7.dp,
            top = if (small) 10.dp else 15.dp)) {
            if (!small) Text(book.categoryName, style = MaterialTheme.typography.labelSmall, color = palette.ink)
            Text(book.title, Modifier.padding(top = if (small) 0.dp else 6.dp), color = palette.ink,
                fontWeight = FontWeight.Bold, fontSize = if (small) 9.sp else 15.sp,
                lineHeight = if (small) 12.sp else 20.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (book.coverUrl != null) {
            AsyncImage(model = book.coverUrl, contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun BookRow(book: Book, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = open).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        BookCover(book, Modifier.size(58.dp, 80.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(book.author + " · " + book.categoryName, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (book.availableCopies > 0) "可借 ${book.availableCopies} 本" else "暂无可借",
                color = if (book.availableCopies > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(19.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
internal fun localDate(epoch: Long): String = dateFormat.format(Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()))

internal fun loanStatus(loan: Loan): String = when {
    loan.returnedAt != null -> "已归还"
    loan.remainingDays < 0 -> "已逾期 ${-loan.remainingDays} 天"
    loan.remainingDays == 0 -> "今天到期"
    else -> "剩余 ${loan.remainingDays} 天"
}
