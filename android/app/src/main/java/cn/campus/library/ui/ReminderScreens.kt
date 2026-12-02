@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campus.library.BuildConfig
import cn.campus.library.data.LibraryException
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.Loan
import cn.campus.library.data.ReminderSettings
import kotlinx.coroutines.CancellationException

private val stages = linkedMapOf(7 to "到期前 7 天", 3 to "到期前 3 天", 1 to "到期前 1 天", 0 to "当天到期", -1 to "逾期")

@Composable
internal fun NoticesScreen(repository: LibraryRepository, open: (String) -> Unit) {
    val model = pager(Unit) { _, page ->
        if (page == 1) repository.syncNotices()
        repository.notices(page)
    }
    val action = rememberAction()
    val state by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!state.loading) model.refresh(quiet = true) }
    PageList(model, "暂无借阅提醒", key = { it.id }) { notice ->
        Column {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !action.running) {
                action.start {
                    if (notice.readAt == null) {
                        try { repository.read(notice.id) }
                        catch (error: Exception) { if (error is CancellationException) throw error }
                    }
                    model.refresh(quiet = true)
                    open(notice.borrowId)
                }
            }.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(notice.title, style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (notice.readAt == null) FontWeight.Bold else FontWeight.Medium)
                    Text(notice.body, style = MaterialTheme.typography.bodyMedium)
                    val status = when {
                        notice.resolvedAt != null -> "借阅状态已更新"
                        notice.readAt == null -> "未读"
                        else -> ""
                    }
                    Text(listOf(localDate(notice.createdAt), status).filter(String::isNotBlank).joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun ReminderSettingsScreen(repository: LibraryRepository, permission: PermissionControl) {
    val model = resource(load = repository::reminderSettings)
    ResourceList(model) { settings ->
        item {
            val action = rememberAction()
            var draftEnabled by rememberSaveable(settings.enabled) { mutableStateOf(settings.enabled) }
            var draftStages by rememberSaveable(settings.stages) { mutableStateOf<List<Int>>(ArrayList(settings.stages)) }
            val draft = ReminderSettings(draftEnabled, stages.keys.filter { it in draftStages })
            val changed = draft.enabled != settings.enabled || draft.stages.toSet() != settings.stages.toSet()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                PermissionBanner(permission)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("借阅提醒", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    Switch(draftEnabled, { draftEnabled = it }, enabled = !action.running,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                for ((stage, label) in stages) {
                    val toggle = {
                        draftStages = ArrayList(if (stage in draftStages) draftStages - stage else draftStages + stage)
                    }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).toggleable(
                        value = stage in draftStages, enabled = draftEnabled && !action.running,
                        role = Role.Checkbox, onValueChange = { toggle() },
                    ).heightIn(min = 45.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), color = if (draftEnabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant)
                        Checkbox(stage in draftStages, null, enabled = draftEnabled && !action.running,
                            modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
                Text("提醒由系统后台检查，送达时间可能延后。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                action.error?.let { ErrorLine(it) }
                Button({
                    action.start("提醒设置已保存") { model.replace(repository.saveReminders(draft)) }
                }, Modifier.fillMaxWidth(), enabled = changed && !action.running) {
                    Text(if (action.running) "正在保存…" else "保存设置")
                }
            }
        }
        if (BuildConfig.DEBUG) item { ReminderDemoForm(repository, permission) }
    }
}

@Composable
private fun ReminderDemoForm(repository: LibraryRepository, permission: PermissionControl) {
    val model = resource(key = "demo-loans") { repository.loans(false, 1).items }
    val data by model.state.collectAsStateWithLifecycle()
    val action = rememberAction()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var stage by rememberSaveable { mutableIntStateOf(0) }
    var chooseLoan by remember { mutableStateOf(false) }
    var chooseStage by remember { mutableStateOf(false) }
    val loans = data.data.orEmpty()
    val selected = loans.firstOrNull { it.id == selectedId } ?: loans.firstOrNull()
    Column(Modifier.fillMaxWidth().padding(top = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SectionTitle("提醒演示")
        if (data.loading) LoadingPanel()
        else if (data.error != null) ErrorLine(data.error!!) { model.refresh() }
        else if (selected == null) Text("借阅一本图书后即可发送演示通知。", style = MaterialTheme.typography.bodyMedium)
        else {
            Box {
                PickerButton(selected.book.title) { chooseLoan = true }
                DropdownMenu(chooseLoan, { chooseLoan = false }) {
                    for (loan: Loan in loans) DropdownMenuItem({ Text(loan.book.title) }, {
                        selectedId = loan.id
                        chooseLoan = false
                    })
                }
            }
            Box {
                PickerButton(stages.getValue(stage)) { chooseStage = true }
                DropdownMenu(chooseStage, { chooseStage = false }) {
                    for ((day, label) in stages) DropdownMenuItem({ Text(label) }, { stage = day; chooseStage = false })
                }
            }
            action.error?.let { ErrorLine(it) }
            OutlinedButton({
                action.start("演示通知已发送") {
                    if (!repository.sendDemo(selected.id, stage)) {
                        throw LibraryException(400, "NOTIFICATIONS_DISABLED", "请先开启系统通知")
                    }
                }
            }, enabled = !action.running && permission.allowed) { Text("发送演示通知") }
        }
    }
}
