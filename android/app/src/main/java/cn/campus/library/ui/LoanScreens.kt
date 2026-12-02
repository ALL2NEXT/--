@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Notifications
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.Loan

@Composable
internal fun LoansScreen(repository: LibraryRepository, permission: PermissionControl, open: (String) -> Unit, discover: () -> Unit) {
    val model = pager(false, load = repository::loans)
    val returned by model.filter.collectAsStateWithLifecycle()
    val list by model.state.collectAsStateWithLifecycle()
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            FilterChip(!returned, { model.select(false) }, { Text("当前借阅") })
            FilterChip(returned, { model.select(true) }, { Text("借阅历史") })
        }
        if (!returned && list.items.isNotEmpty() && !permission.allowed) {
            PermissionBanner(permission, Modifier.padding(horizontal = 20.dp, vertical = 5.dp))
        }
        PageList(model, if (returned) "暂无归还记录" else "没有正在借阅的图书", Modifier.weight(1f),
            key = { it.id }, emptyAction = "查找图书".takeUnless { returned }, onEmptyAction = discover) {
            LoanRow(it) { open(it.id) }
        }
    }
}

@Composable
internal fun ReturnedScreen(repository: LibraryRepository, open: (String) -> Unit) {
    val model = pager(true, load = repository::loans)
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    PageList(model, "暂无归还记录", key = { it.id }) { loan -> LoanRow(loan) { open(loan.id) } }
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
    val (bg, ink) = when {
        loan.returnedAt != null -> scheme.surfaceContainerHigh to scheme.onSurfaceVariant
        loan.remainingDays < 0 -> scheme.errorContainer to scheme.onErrorContainer
        loan.remainingDays <= 3 -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    Surface(shape = RoundedCornerShape(20.dp), color = bg, contentColor = ink) {
        Text(loanStatus(loan), Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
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
                val returned = loan.returnedAt
                Text(if (returned == null) "应还 ${localDate(loan.dueAt)}" else "归还 ${localDate(returned)}",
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
internal fun LoanScreen(repository: LibraryRepository, id: String, openBook: (String) -> Unit) {
    val model = resource(load = { repository.loan(id) })
    val state by model.state.collectAsStateWithLifecycle()
    val action = rememberAction()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val active = state.data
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
                        if (loan.book.listed || loan.returnedAt == null) {
                            TextButton({ openBook(loan.book.id) }) { Text("查看图书") }
                        }
                    }
                }
            }
            item {
                MetadataPanel("借阅记录", buildList {
                    add("借阅日期" to localDate(loan.borrowedAt))
                    add("应还日期" to localDate(loan.dueAt))
                    loan.returnedAt?.let { add("归还日期" to localDate(it)) }
                    add("续借次数" to "${loan.renewals} / ${loan.renewalLimit} 次")
                    add("馆藏位置" to loan.book.location)
                })
            }
            if (loan.returnedAt == null && !loan.canRenew) item {
                Text(if (loan.remainingDays < 0) "逾期图书不能续借，请尽快归还。" else "本次借阅的可续借次数已用完。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (active != null && active.returnedAt == null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                action.error?.let { ErrorLine(it) }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ pending = "renew" }, Modifier.weight(1f), enabled = active.canRenew && !action.running) {
                        Text("续借")
                    }
                    Button({ pending = "return" }, Modifier.weight(1f), enabled = !action.running) {
                        Text(if (action.running) "正在处理…" else "归还")
                    }
                }
            }
        }
    }
    val choice = pending
    if (choice != null && active != null) {
        val renew = choice == "renew"
        val description = if (renew) "续借后，应还日期延长 ${active.renewalDays} 天。" else "确认归还《${active.book.title}》？"
        Confirm(if (renew) "续借图书" else "归还图书", description, if (renew) "确认续借" else "确认归还",
            { pending = null }) {
            pending = null
            action.start(if (renew) "续借成功" else "归还成功") {
                model.replace(if (renew) repository.renew(id) else repository.returnBook(id))
            }
        }
    }
}
