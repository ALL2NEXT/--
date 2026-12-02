@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cn.campus.library.BuildConfig
import cn.campus.library.data.Category
import cn.campus.library.data.LibraryRepository
import cn.campus.library.data.ProfileUpdate
import cn.campus.library.data.User
import coil3.compose.AsyncImage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

@Composable
internal fun AccountScreen(repository: LibraryRepository, user: User, open: (String) -> Unit) {
    val model = resource(initial = user, load = repository::profile)
    val action = rememberAction()
    var confirm by rememberSaveable { mutableStateOf(false) }
    ResourceList(model) {
        item {
            Surface(onClick = { open("profile") }, modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(13.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Avatar(user)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(user.nickname, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(listOf(user.studentNo, user.college).filter(String::isNotBlank).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "个人资料", Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        item {
            AccountLink("我的收藏", Icons.Default.FavoriteBorder) { open("favorites") }
            AccountLink("借阅历史", Icons.Default.DateRange) { open("returned") }
            AccountLink("浏览历史", Icons.AutoMirrored.Filled.List) { open("history") }
            AccountLink("阅读偏好", Icons.Default.Star) { open("preferences") }
            AccountLink("消息中心", Icons.Default.Notifications) { open("notices") }
            AccountLink("提醒设置", Icons.Default.Settings) { open("reminders") }
            AccountLink("关于应用", Icons.Default.Info) { open("about") }
        }
        item {
            Column {
                action.error?.let { ErrorLine(it) }
                TextButton({ confirm = true }, Modifier.fillMaxWidth(), enabled = !action.running) {
                    Text(if (action.running) "正在退出…" else "退出登录", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirm) Confirm("退出登录", "退出后，当前设备将停止接收此账号的借阅提醒。", "确认退出",
        { confirm = false }) {
        confirm = false
        action.start { repository.signOut() }
    }
}

@Composable
private fun Avatar(user: User) {
    Surface(Modifier.size(58.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Box(contentAlignment = Alignment.Center) {
            Text(user.nickname.take(1), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
            if (user.avatarUrl != null) AsyncImage(user.avatarUrl, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun AccountLink(label: String, icon: ImageVector, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = open)
        .heightIn(min = 53.dp).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(21.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(19.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun ProfileScreen(repository: LibraryRepository) {
    val model = resource(load = repository::profile)
    ResourceList(model) { user ->
        item {
            val action = rememberAction()
            var nickname by rememberSaveable(user.nickname) { mutableStateOf(user.nickname) }
            var college by rememberSaveable(user.college) { mutableStateOf(user.college) }
            var major by rememberSaveable(user.major) { mutableStateOf(user.major) }
            var avatar by rememberSaveable(user.avatarUrl) { mutableStateOf(user.avatarUrl.orEmpty()) }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(user)
                    Column {
                        Text("学号", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                        Text(user.studentNo, style = MaterialTheme.typography.titleMedium)
                    }
                }
                EditField("昵称", nickname, 30, !action.running) { nickname = it }
                EditField("学院", college, 80, !action.running) { college = it }
                EditField("专业", major, 80, !action.running) { major = it }
                OutlinedTextField(avatar, { if (it.length <= 500) avatar = it }, Modifier.fillMaxWidth(),
                    label = { Text("头像链接（选填）") }, singleLine = true, enabled = !action.running,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                action.error?.let { ErrorLine(it) }
                val input = ProfileUpdate(nickname.trim(), avatar.trim().ifBlank { null }, college.trim(), major.trim())
                val original = ProfileUpdate(user.nickname, user.avatarUrl, user.college, user.major)
                Button(
                    { action.start("资料已保存") { model.replace(repository.updateProfile(input)) } }, Modifier.fillMaxWidth(),
                    enabled = !action.running && input.nickname.isNotEmpty() && input != original,
                ) { Text(if (action.running) "正在保存…" else "保存资料") }
            }
        }
    }
}

@Composable
private fun EditField(label: String, value: String, limit: Int, enabled: Boolean, update: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= limit) update(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, enabled = enabled)
}

private data class PreferenceData(val categories: List<Category>, val selected: List<String>)

@Composable
internal fun PreferencesScreen(repository: LibraryRepository) {
    val model = resource {
        coroutineScope {
            val categories = async { repository.categories() }
            PreferenceData(categories.await(), repository.preferences().categoryIds)
        }
    }
    ResourceList(model) { data ->
        if (data.categories.isEmpty()) item { EmptyPanel("暂无可选分类") }
        else item {
            var selected by rememberSaveable(data.selected) { mutableStateOf<List<String>>(ArrayList(data.selected)) }
            val action = rememberAction()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("选择你想在首页多看到的分类。", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (category in data.categories) {
                        FilterChip(category.id in selected, {
                            selected = ArrayList(if (category.id in selected) selected - category.id else selected + category.id)
                        }, label = { Text(category.name) }, enabled = !action.running)
                    }
                }
                action.error?.let { ErrorLine(it) }
                Button({
                    action.start("阅读偏好已保存") {
                        model.replace(data.copy(selected = repository.savePreferences(selected).categoryIds))
                    }
                }, Modifier.fillMaxWidth(), enabled = selected.toSet() != data.selected.toSet() && !action.running) {
                    Text(if (action.running) "正在保存…" else "保存偏好")
                }
            }
        }
    }
}

@Composable
internal fun PersonalBooks(repository: LibraryRepository, favorites: Boolean, open: (String) -> Unit, discover: () -> Unit) {
    val model = pager(Unit) { _, number -> if (favorites) repository.favorites(number) else repository.history(number) }
    RefreshOnMutation(repository) { model.refresh(quiet = true) }
    PageList(model, if (favorites) "还没有收藏图书" else "还没有浏览记录", key = { it.id },
        emptyAction = "查找图书", onEmptyAction = discover) { row ->
        Column {
            BookRow(row) { open(row.id) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun AboutScreen() {
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Text("校园图书", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("版本 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        Text("高校图书推荐与借阅提醒毕业设计。馆藏和借阅为模拟业务。", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
