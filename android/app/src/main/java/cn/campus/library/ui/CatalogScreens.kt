@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campus.library.data.Book
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.Loan
import cn.campus.library.data.Recommendation
import kotlinx.coroutines.CancellationException

internal data class DiscoveryJump(val category: String? = null, val sort: String = "newest", val focus: Boolean = false)
private data class DiscoveryFilter(val query: String = "", val category: String? = null, val sort: String = "newest")
private data class ShelfBook(val book: Book, val detail: String = book.author)

@Composable
internal fun HomeScreen(
    repository: LibraryRepository, account: String, book: (String) -> Unit, loan: (String) -> Unit,
    discover: (DiscoveryJump) -> Unit, preferences: () -> Unit,
) {
    val model = resource(load = repository::home)
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    val active by remember(repository, account) { repository.activeLoans(account) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val today = LocalCampusToday.current
    val upcoming = active.filter { it.remainingDays(today) in 0..7 }
    val overdue = active.filter { it.remainingDays(today) < 0 }
    Column(Modifier.fillMaxSize()) {
        val summary = upcoming.ifEmpty { overdue }
        summary.firstOrNull()?.let { alert ->
            Box(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                HomeDue(alert, summary.size) { loan(alert.id) }
            }
        }
        ResourceList(model, Modifier.weight(1f)) { home ->
            item {
                Surface(onClick = { discover(DiscoveryJump(focus = true)) }, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.primary)
                        Text("搜索书名、作者或 ISBN", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { SectionTitle("为你推荐", "阅读偏好", preferences) }
            val featured = home.recommended.firstOrNull()
            if (featured != null) {
                item { FeaturedBook(featured) { book(featured.book.id) } }
                if (home.recommended.size > 1) {
                    item { Shelf(home.recommended.drop(1).map { ShelfBook(it.book, it.reason) }, book) }
                }
            } else {
                item { EmptyPanel("暂无推荐", "找书") { discover(DiscoveryJump()) } }
            }
            if (home.categories.isNotEmpty()) {
                item { SectionTitle("图书分类", "查看全部") { discover(DiscoveryJump()) } }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(home.categories, key = { it.id }) { category ->
                            FilterChip(selected = false, onClick = { discover(DiscoveryJump(category = category.id)) },
                                label = { Text(category.name) })
                        }
                    }
                }
            }
            if (home.popular.isNotEmpty()) {
                item { SectionTitle("应用内热门图书", "更多") { discover(DiscoveryJump(sort = "popular")) } }
                item { Shelf(home.popular.map { ShelfBook(it) }, book) }
            }
            item {
                Text("图书目录使用模拟馆藏数据。", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HomeDue(loan: Loan, number: Int, open: () -> Unit) {
    val color = MaterialTheme.colorScheme
    val days = loan.remainingDays(LocalCampusToday.current)
    val overdue = days < 0
    val foreground = if (overdue) color.onErrorContainer else color.onTertiaryContainer
    Surface(onClick = open, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp),
        color = if (overdue) color.errorContainer else color.tertiaryContainer, contentColor = foreground) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Notifications, null, Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(loan.book.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("应还 ${loan.dueDate} · ${loanStatus(loan, days)}", style = MaterialTheme.typography.bodySmall)
            }
            if (number > 1) Text("另有 ${number - 1} 本", style = MaterialTheme.typography.bodySmall)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(19.dp))
        }
    }
}

@Composable
private fun FeaturedBook(featured: Recommendation, open: () -> Unit) {
    Surface(onClick = open, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = Color(0xFF234F3C), contentColor = Color(0xFFF0F6E9)) {
        Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(featured.book.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(featured.book.author, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFD2E3D4))
                Text(featured.reason, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD2E3D4), maxLines = 3,
                    overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("查看图书", Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelLarge)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(17.dp))
                }
            }
            BookCover(featured.book, Modifier.size(96.dp, 137.dp))
        }
    }
}

@Composable
private fun Shelf(books: List<ShelfBook>, open: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        items(books, key = { it.book.id }) { item ->
            Column(
                Modifier.width(105.dp).clip(RoundedCornerShape(10.dp)).clickable { open(item.book.id) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BookCover(item.book, Modifier.size(105.dp, 141.dp))
                Text(item.book.title, Modifier.padding(top = 3.dp), style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun DiscoverScreen(repository: LibraryRepository, jump: DiscoveryJump?, consumed: () -> Unit, open: (String) -> Unit) {
    val model = pager(DiscoveryFilter(category = jump?.category, sort = jump?.sort ?: "newest")) { filter, page ->
        repository.books(filter.query, filter.category, filter.sort, page)
    }
    val categoryModel = resource(key = "categories", load = repository::categories)
    val categoryState by categoryModel.state.collectAsStateWithLifecycle()
    val filter by model.filter.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var categoryMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    LaunchedEffect(jump) {
        if (jump != null) {
            model.select(DiscoveryFilter(category = jump.category, sort = jump.sort))
            if (jump.focus) {
                focus.requestFocus()
                keyboard?.show()
            }
            consumed()
        }
    }
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            OutlinedTextField(
                filter.query, { if (it.length <= 120) model.select(filter.copy(query = it), debounce = true) },
                Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text("搜索图书") }, placeholder = { Text("书名、作者或 ISBN") },
                singleLine = true, shape = RoundedCornerShape(19.dp),
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (filter.query.isNotEmpty()) IconButton({ model.select(filter.copy(query = "")) }) {
                        Icon(Icons.Default.Clear, "清空搜索")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus(); model.refresh() }),
            )
            val categories = categoryState.data.orEmpty()
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box {
                    val category = categories.firstOrNull { it.id == filter.category }
                    PickerButton(category?.name ?: "全部分类") { categoryMenu = true }
                    DropdownMenu(categoryMenu, { categoryMenu = false }) {
                        DropdownMenuItem(text = { Text("全部分类") }, onClick = {
                            model.select(filter.copy(category = null)); categoryMenu = false
                        })
                        for (item in categories) DropdownMenuItem(text = { Text(item.name) }, onClick = {
                            model.select(filter.copy(category = item.id)); categoryMenu = false
                        })
                    }
                }
                Box {
                    PickerButton(if (filter.sort == "popular") "应用内热门" else "最近收录") { sortMenu = true }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        DropdownMenuItem({ Text("最近收录") }, { model.select(filter.copy(sort = "newest")); sortMenu = false })
                        DropdownMenuItem({ Text("应用内热门") }, { model.select(filter.copy(sort = "popular")); sortMenu = false })
                    }
                }
            }
            categoryState.error?.let { ErrorLine("无法加载分类") { categoryModel.refresh() } }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val filtered = filter.query.isNotBlank() || filter.category != null
        Text("模拟馆藏", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        PageList(model, if (filtered) "没有符合条件的图书" else "目录暂无图书", Modifier.weight(1f),
            key = { it.id }, emptyAction = "清空筛选".takeIf { filtered },
            onEmptyAction = { model.select(DiscoveryFilter()) }) { row ->
            Column {
                BookRow(row) { focusManager.clearFocus(); open(row.id) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
internal fun PickerButton(label: String, open: () -> Unit) {
    OutlinedButton(open) {
        Text(label)
        Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
    }
}

@Composable
internal fun BookScreen(repository: LibraryRepository, id: String, open: (String) -> Unit, openLoan: (String) -> Unit) {
    val model = resource(load = { repository.book(id) })
    val state by model.state.collectAsStateWithLifecycle()
    val action = rememberAction()
    var confirming by rememberSaveable { mutableStateOf(false) }
    var viewed by rememberSaveable { mutableStateOf(false) }
    val details = state.data
    LaunchedEffect(details?.book?.id) {
        if (!viewed && details?.book?.listed == true) {
            try {
                repository.viewed(id)
                viewed = true
            } catch (error: Exception) { if (error is CancellationException) throw error }
        }
    }
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    Column(Modifier.fillMaxSize()) {
        ResourceList(model, Modifier.weight(1f)) { detail ->
            val book = detail.book
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(17.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    BookCover(book, Modifier.size(113.dp, 157.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(book.categoryName, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        Text(book.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(book.author, style = MaterialTheme.typography.bodyLarge)
                        Text(book.publisher, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                        Text("ISBN ${book.isbn}", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                MetadataPanel("模拟馆藏", listOf("示例位置" to book.location))
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("内容简介")
                    Text(book.description, style = MaterialTheme.typography.bodyLarge)
                    if (book.tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (tag in book.tags) Text(tag, Modifier.clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 9.dp, vertical = 5.dp),
                            color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (detail.similar.isNotEmpty()) {
                item { SectionTitle("相似图书") }
                item { Shelf(detail.similar.map { ShelfBook(it) }, open) }
            }
        }
        if (details != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                action.error?.let { ErrorLine(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = {
                            action.start(if (details.favorite) "已取消收藏" else "已收藏") {
                                model.replace(details.copy(favorite = repository.favorite(id, !details.favorite)))
                            }
                        }, enabled = !action.running && details.book.listed,
                    ) {
                        Icon(if (details.favorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null,
                            Modifier.size(18.dp))
                        Text(if (details.favorite) "已收藏" else "收藏", Modifier.padding(start = 6.dp))
                    }
                    Button(
                        onClick = {
                            val loan = details.activeBorrowId
                            if (loan == null) confirming = true else openLoan(loan)
                        }, modifier = Modifier.weight(1f),
                        enabled = !action.running && (details.activeBorrowId != null || details.book.listed),
                    ) {
                        val label = when {
                            action.running -> "正在处理…"
                            details.activeBorrowId != null -> "查看借阅记录"
                            !details.book.listed -> "目录已停用"
                            else -> "登记借阅"
                        }
                        Text(label)
                    }
                }
            }
        }
    }
    if (confirming && details != null) {
        RegistrationDialog(repository, details.book, { confirming = false }) { loan ->
            confirming = false
            model.replace(details.copy(book = loan.book, activeBorrowId = loan.id))
            openLoan(loan.id)
        }
    }
}

@Composable
internal fun MetadataPanel(title: String, rows: List<Pair<String, String>>) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for ((label, value) in rows) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                Text(value, Modifier.weight(1.5f), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
