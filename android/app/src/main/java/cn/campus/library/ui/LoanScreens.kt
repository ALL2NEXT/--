@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campus.library.data.Book
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.Loan
import cn.campus.library.data.Registration
import cn.campus.library.reminders.ReminderState
import java.time.LocalDate

@Composable
internal fun LoansScreen(
    repository: LibraryRepository, account: String, permission: PermissionControl, open: (String) -> Unit,
    discover: () -> Unit, settings: () -> Unit,
) {
    var history by rememberSaveable { mutableStateOf(false) }
    val active by remember(repository, account) { repository.activeLoans(account) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val sync by remember(repository, account) { repository.reminderState(account) }
        .collectAsStateWithLifecycle(initialValue = ReminderState(account))
    val today = LocalCampusToday.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            FilterChip(!history, { history = false }, { Text("当前借阅") })
            FilterChip(history, { history = true }, { Text("借阅历史") })
        }
        if (history) {
            val model = pager(Unit) { _, page -> repository.returnedLoans(page) }
            RefreshOnMutation(repository) { model.refresh(quiet = true) }
            PageList(model, "暂无归还记录", modifier = Modifier.weight(1f), key = { it.id }) { loan ->
                LoanRow(loan) { open(loan.id) }
            }
        } else {
            val overdue = active.filter { it.remainingDays(today) < 0 }
            val dueSoon = active.filter { it.remainingDays(today) in 0..7 }
            val later = active.filter { it.remainingDays(today) > 7 }
            LazyColumn(Modifier.weight(1f), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(discover, Modifier.weight(1f)) { Text("登记借阅") }
                        OutlinedButton(settings, Modifier.weight(1f)) { Text("提醒设置") }
                    }
                    SyncStatus(sync, repository::syncNow)
                    if (sync.enabled) PermissionBanner(permission)
                }
                if (active.isEmpty()) {
                    item { EmptyPanel(if (sync.lastSyncedAt != null) "暂无当前借阅登记" else "等待同步借阅记录") }
                }
                for ((label, loans) in listOf("逾期记录" to overdue, "即将到期" to dueSoon, "其他当前借阅" to later)) {
                    if (loans.isEmpty()) continue
                    item { SectionTitle(label) }
                    items(loans, key = { it.id }) { loan -> LoanRow(loan) { open(loan.id) } }
                }
            }
        }
    }
}

@Composable
internal fun PermissionBanner(permission: PermissionControl, modifier: Modifier = Modifier) {
    if (permission.allowed) return
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(start = 12.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Notifications, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text("系统提醒未开启", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer)
            TextButton(permission.request) { Text("开启通知") }
        }
    }
}

@Composable
private fun LoanBadge(loan: Loan) {
    val scheme = MaterialTheme.colorScheme
    val days = loan.remainingDays(LocalCampusToday.current)
    val (bg, ink) = when {
        loan.returnedDate != null -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        days < 0 -> scheme.errorContainer to scheme.onErrorContainer
        days <= 3 -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    Surface(shape = RoundedCornerShape(20.dp), color = bg, contentColor = ink) {
        Text(loanStatus(loan, days), Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun LoanRow(loan: Loan, open: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = open).padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BookCover(loan.book, Modifier.size(53.dp, 75.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(loan.book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val returned = loan.returnedDate
                Text(if (returned == null) "应还 ${loan.dueDate}" else "归还 $returned",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LoanBadge(loan)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(19.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun LoanScreen(repository: LibraryRepository, id: String, openBook: (String) -> Unit, close: () -> Unit) {
    val model = resource(load = { repository.loan(id) })
    val state by model.state.collectAsStateWithLifecycle()
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    val delete = rememberAction()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val current = state.data
    Column(Modifier.fillMaxSize()) {
        ResourceList(model, Modifier.weight(1f)) { loan ->
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    BookCover(loan.book, Modifier.size(98.dp, 136.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(loan.book.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(loan.book.author, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LoanBadge(loan)
                        if (loan.book.listed || loan.returnedDate == null) {
                            TextButton({ openBook(loan.book.id) }) { Text("查看图书") }
                        }
                    }
                }
            }
            item {
                MetadataPanel("借阅登记", buildList {
                    add("借阅日期" to loan.borrowedDate)
                    add("应还日期" to loan.dueDate)
                    loan.returnedDate?.let { add("实际归还日期" to it) }
                })
            }
            item {
                delete.error?.let { ErrorLine(it) }
                TextButton({ pending = "delete" }, enabled = !delete.running && state.error == null) {
                    Text("删除记录", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (current != null && current.returnedDate == null && state.error == null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ pending = "due" }, Modifier.weight(1f), enabled = !delete.running) {
                    Text("修改应还日期")
                }
                Button({ pending = "return" }, Modifier.weight(1f), enabled = !delete.running) { Text("标记已归还") }
            }
        }
    }
    if (current != null) when (pending) {
        "delete" -> Confirm("删除借阅记录", "删除《${current.book.title}》的这条错误登记？", "删除", { pending = null }) {
            pending = null
            delete.start {
                repository.deleteLoan(id)
                close()
            }
        }
        "due", "return" -> {
            val returning = pending == "return"
            ChangeLoanDateDialog(current, returning, { pending = null }) { date ->
                model.replace(if (returning) repository.returnLoan(id, date) else repository.updateDueDate(id, date))
                pending = null
            }
        }
    }
}

@Composable
internal fun RegistrationDialog(
    repository: LibraryRepository, book: Book, close: () -> Unit, registered: (Loan) -> Unit,
) {
    val today = LocalCampusToday.current
    var borrowed by rememberSaveable { mutableStateOf(today.toString()) }
    var due by rememberSaveable { mutableStateOf<String?>(null) }
    val action = rememberAction()
    val dateError = when {
        borrowed > today.toString() -> "借阅日期不能晚于今天"
        due?.let { it < borrowed } == true -> "应还日期不能早于借阅日期"
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!action.running) close() },
        title = { Text("登记借阅") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("《${book.title}》")
                Text("请在学校图书馆借书后填写以下日期。")
                DateField("借阅日期", borrowed, today, !action.running) { borrowed = it }
                DateField("应还日期", due, LocalDate.parse(borrowed), !action.running) { due = it }
                (dateError ?: action.error)?.let { ErrorLine(it) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val dueDate = due ?: return@Button
                action.start {
                    registered(repository.registerLoan(Registration(book.id, borrowed, dueDate)))
                }
            }, enabled = due != null && dateError == null && !action.running) {
                Text(if (action.running) "正在登记…" else "保存登记")
            }
        },
        dismissButton = { TextButton(close, enabled = !action.running) { Text("取消") } },
    )
}

@Composable
private fun ChangeLoanDateDialog(loan: Loan, returning: Boolean, close: () -> Unit, save: suspend (String) -> Unit) {
    val today = LocalCampusToday.current
    var date by rememberSaveable { mutableStateOf(if (returning) today.toString() else loan.dueDate) }
    val label = if (returning) "实际归还日期" else "应还日期"
    val action = rememberAction()
    val dateError = when {
        date < loan.borrowedDate -> "日期不能早于借阅日期"
        returning && date > today.toString() -> "归还日期不能晚于今天"
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!action.running) close() },
        title = { Text(if (returning) "标记已归还" else "修改应还日期") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (returning) Text("请在学校图书馆完成实际归还后标记。")
                DateField(label, date, today, !action.running) { date = it }
                (dateError ?: action.error)?.let { ErrorLine(it) }
            }
        },
        confirmButton = {
            Button({ action.start { save(date) } }, enabled = dateError == null && !action.running) {
                Text(if (action.running) "正在保存…" else "保存")
            }
        },
        dismissButton = { TextButton(close, enabled = !action.running) { Text("取消") } },
    )
}

@Composable
private fun DateField(label: String, value: String?, fallback: LocalDate, enabled: Boolean, select: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedButton(onClick = {
        val initial = value?.let { LocalDate.parse(it) } ?: fallback
        DatePickerDialog(context, { _, year, month, day ->
            select(LocalDate.of(year, month + 1, day).toString())
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
    }, modifier = Modifier.fillMaxWidth(), enabled = enabled) {
        Text("$label  ${value ?: "请选择"}")
    }
}
