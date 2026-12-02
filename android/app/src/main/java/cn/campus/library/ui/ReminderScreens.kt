package cn.campus.library.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campus.library.BuildConfig
import cn.campus.library.data.LibraryException
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.ReminderSettings
import cn.campus.library.reminders.CampusDates
import cn.campus.library.reminders.ReminderState
import java.time.Instant
import java.time.format.DateTimeFormatter

private val stages = linkedMapOf(7 to "到期前 7 天", 3 to "到期前 3 天", 1 to "到期前 1 天", 0 to "到期当天", -1 to "首次发现逾期")
private val syncDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(CampusDates.zone)

@Composable
internal fun SyncStatus(state: ReminderState, sync: () -> Unit) {
    val last = state.lastSyncedAt?.let { syncDateFormatter.format(Instant.ofEpochMilli(it)) }
    val text = when {
        state.syncFailed && last != null -> "同步失败。上次成功 $last"
        state.syncFailed -> "同步失败。等待首次同步"
        last != null -> "上次同步 $last"
        else -> "等待首次同步"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(sync) { Text("同步") }
    }
}

@Composable
internal fun ReminderSettingsScreen(repository: LibraryRepository, account: String, permission: PermissionControl) {
    val state by remember(repository, account) { repository.reminderState(account) }
        .collectAsStateWithLifecycle(initialValue = ReminderState(account))
    val settings = state.settings
    val action = rememberAction()
    var draftEnabled by rememberSaveable(settings.enabled) { mutableStateOf(settings.enabled) }
    var draftMask by rememberSaveable(state.stageMask) { mutableIntStateOf(state.stageMask) }
    val draft = ReminderSettings(draftEnabled, stages.keys.filterIndexed { index, _ -> draftMask and (1 shl index) != 0 })
    val changed = draft != settings
    LazyColumn(contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SyncStatus(state, repository::syncNow)
                if (state.settingsPending) Text("设置已在本机生效，等待同步", style = MaterialTheme.typography.bodySmall)
                if (draftEnabled) PermissionBanner(permission)
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("借阅提醒", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    Switch(draftEnabled, { draftEnabled = it }, enabled = !action.running,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                for ((index, stage) in stages.keys.withIndex()) {
                    val enabled = draftEnabled && !action.running
                    val selected = draftMask and (1 shl index) != 0
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).toggleable(
                        value = selected, enabled = enabled, role = Role.Checkbox,
                        onValueChange = { draftMask = draftMask xor (1 shl index) },
                    ).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stages.getValue(stage), Modifier.weight(1f), color = if (draftEnabled) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant)
                        Checkbox(selected, null, enabled = enabled, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
                Text("系统在后台检查提醒，通知可能延后。同步过的记录可在离线时继续提醒。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                action.error?.let { ErrorLine(it) }
                Button({ action.start("提醒设置已在本机保存") { repository.saveReminders(draft) } },
                    Modifier.fillMaxWidth(), enabled = changed && !action.running) {
                    Text(if (action.running) "正在保存…" else "保存设置")
                }
            }
        }
        if (BuildConfig.DEBUG) item { ReminderDemoForm(repository, account, permission) }
    }
}

@Composable
private fun ReminderDemoForm(repository: LibraryRepository, account: String, permission: PermissionControl) {
    val loans by remember(repository, account) { repository.activeLoans(account) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val action = rememberAction()
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var stage by rememberSaveable { mutableIntStateOf(0) }
    var chooseLoan by remember { mutableStateOf(false) }
    var chooseStage by remember { mutableStateOf(false) }
    val selected = loans.firstOrNull { it.id == selectedId } ?: loans.firstOrNull()
    Column(Modifier.fillMaxWidth().padding(top = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SectionTitle("提醒演示")
        if (selected == null) Text("同步一条当前借阅记录后即可演示。", style = MaterialTheme.typography.bodyMedium)
        else {
            Box {
                PickerButton(selected.book.title) { chooseLoan = true }
                DropdownMenu(chooseLoan, { chooseLoan = false }) {
                    for (loan in loans) DropdownMenuItem({ Text(loan.book.title) }, {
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
                        throw LibraryException(400, "PREVIEW_UNAVAILABLE", "演示发送失败，请检查系统通知和当前记录")
                    }
                }
            }, enabled = !action.running && permission.allowed) { Text("发送演示通知") }
        }
    }
}
