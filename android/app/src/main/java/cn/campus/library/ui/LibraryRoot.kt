@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package cn.campus.library.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cn.campus.library.LibraryApplication
import cn.campus.library.R
import cn.campus.library.data.AuthState
import cn.campus.library.data.Credentials
import cn.campus.library.data.LibraryRepository
import cn.campus.library.reminders.CampusDates
import cn.campus.library.reminders.LoanLink
import cn.campus.library.reminders.ReminderWork
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

@Composable
fun LibraryRoot(app: LibraryApplication, pending: LoanLink?, consumeLink: () -> Unit) {
    val repository = app.repository
    val account by repository.auth.collectAsStateWithLifecycle()
    val feedback = remember { SnackbarHostState() }
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    val today by produceState(CampusDates.today(), resumes) {
        while (true) {
            val now = Instant.now()
            value = CampusDates.today(now)
            val next = value.plusDays(1).atStartOfDay(CampusDates.zone).toInstant()
            delay(Duration.between(now, next).toMillis().coerceAtLeast(1))
        }
    }
    LaunchedEffect(repository) { repository.restore() }
    CompositionLocalProvider(LocalFeedback provides feedback, LocalCampusToday provides today) {
        when (val state = account) {
            AuthState.Loading -> Scaffold { padding ->
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { LoadingPanel() }
            }
            AuthState.SignedOut -> Scaffold(snackbarHost = { SnackbarHost(feedback) }) { padding ->
                Authentication(repository, Modifier.padding(padding).consumeWindowInsets(padding))
            }
            is AuthState.SignedIn -> key(state.user.id) { LibraryNavigation(app, state, pending, consumeLink) }
        }
    }
}

private val tabs = listOf(
    Triple("home", "推荐", Icons.Default.Home),
    Triple("discover", "找书", Icons.Default.Search),
    Triple("loans", "提醒", Icons.Default.Notifications),
    Triple("account", "我的", Icons.Default.Person),
)

internal data class PermissionControl(val allowed: Boolean, val request: () -> Unit)

@Composable
private fun LibraryNavigation(app: LibraryApplication, signedIn: AuthState.SignedIn, pending: LoanLink?, consume: () -> Unit) {
    val repository = app.repository
    val account = signedIn.user.id
    val context = LocalContext.current
    val feedback = LocalFeedback.current
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route ?: "home"
    val selected = tabs.firstOrNull { it.first == route }
    var discoveryJump by remember { mutableStateOf<DiscoveryJump?>(null) }
    var allowed by remember { mutableStateOf(app.notifier.allowed()) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = app.notifier.allowed()
        if (allowed) ReminderWork.checkNow(app)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = app.notifier.allowed() }
    val permission = PermissionControl(allowed) {
        if (Build.VERSION.SDK_INT >= 33 && !allowed && !asked &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            asked = true
            permissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    fun tab(path: String) = nav.navigate(path) {
        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    fun open(path: String) = nav.navigate(path) { launchSingleTop = true }
    fun discover(jump: DiscoveryJump?) {
        discoveryJump = jump
        tab("discover")
    }
    fun book(id: String) = open("book/" + id)
    fun loan(id: String) = open("loan/" + id)

    LaunchedEffect(pending) {
        val link = pending ?: return@LaunchedEffect
        if (link.userId == signedIn.user.id) {
            loan(link.loanId)
            consume()
        } else {
            consume()
            feedback.showSnackbar("这条通知属于其他账号")
        }
    }
    LaunchedEffect(signedIn.choosePreferences) {
        if (signedIn.choosePreferences) {
            open("preferences")
            repository.preferencesOffered()
        }
    }
    val title = when (route) {
        "home" -> "推荐"
        "loans" -> "提醒"
        "account" -> "我的"
        "book/{id}" -> "图书详情"
        "loan/{id}" -> "借阅详情"
        "profile" -> "个人资料"
        "favorites" -> "我的收藏"
        "preferences" -> "阅读偏好"
        "reminders" -> "提醒设置"
        "about" -> "关于应用"
        else -> "找书"
    }
    Scaffold(
        snackbarHost = { SnackbarHost(feedback) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (route == "home") Logo(30)
                        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    }
                },
                navigationIcon = {
                    if (selected == null) IconButton({ nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
            )
        },
        bottomBar = {
            if (selected != null) Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    for ((path, label, icon) in tabs) {
                        NavigationBarItem(selected = route == path, onClick = { tab(path) },
                            icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, "home", Modifier.padding(padding).consumeWindowInsets(padding).imePadding()) {
            composable("home") {
                HomeScreen(repository, account, ::book, ::loan, ::discover) { open("preferences") }
            }
            composable("discover") {
                DiscoverScreen(repository, discoveryJump, { discoveryJump = null }, ::book)
            }
            composable("loans") {
                LoansScreen(repository, account, permission, ::loan, { discover(DiscoveryJump(focus = true)) }) {
                    open("reminders")
                }
            }
            composable("account") { AccountScreen(repository, signedIn.user, ::open) }
            composable("book/{id}") { entry ->
                BookScreen(repository, requireNotNull(entry.arguments?.getString("id")), ::book, ::loan)
            }
            composable("loan/{id}") { entry ->
                LoanScreen(repository, requireNotNull(entry.arguments?.getString("id")), ::book) { nav.popBackStack() }
            }
            composable("profile") { ProfileScreen(repository) }
            composable("favorites") { FavoriteBooks(repository, ::book) { discover(null) } }
            composable("preferences") { PreferencesScreen(repository) }
            composable("reminders") { ReminderSettingsScreen(repository, account, permission) }
            composable("about") { AboutScreen() }
        }
    }
}

@Composable
private fun Logo(size: Int) {
    Image(painterResource(R.drawable.ic_library), null, Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)))
}

@Composable
private fun Authentication(repository: LibraryRepository, modifier: Modifier = Modifier) {
    var register by rememberSaveable { mutableStateOf(false) }
    var studentNo by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val action = rememberAction()
    val focus = LocalFocusManager.current
    val validStudentNo = studentNo.trim().matches(Regex("[a-zA-Z0-9]{4,24}"))
    val ready = validStudentNo && password.length >= 8 && (!register || nickname.isNotBlank())
    fun submit() {
        if (!ready) return
        focus.clearFocus()
        action.start { repository.signIn(Credentials(studentNo.trim(), password, nickname.trim().takeIf { register }), register) }
    }
    Box(modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(top = 32.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(15.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Logo(42)
                Text("校园图书", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(if (register) "创建账号" else "登录", Modifier.padding(top = 18.dp, bottom = 3.dp),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(studentNo, { if (it.length <= 24) studentNo = it }, Modifier.fillMaxWidth(),
                label = { Text("学号") }, singleLine = true, enabled = !action.running,
                supportingText = if (studentNo.isNotBlank() && !validStudentNo) ({ Text("使用 4–24 位字母或数字") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next))
            if (register) OutlinedTextField(nickname, { if (it.length <= 30) nickname = it }, Modifier.fillMaxWidth(),
                label = { Text("昵称") }, singleLine = true, enabled = !action.running,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
            OutlinedTextField(password, { if (it.length <= 96) password = it }, Modifier.fillMaxWidth(),
                label = { Text("密码") }, singleLine = true, enabled = !action.running,
                supportingText = if (register) ({ Text("至少 8 个字符") }) else null,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = { TextButton({ visible = !visible }) { Text(if (visible) "隐藏" else "显示") } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }))
            action.error?.let { ErrorLine(it) }
            Button(::submit, Modifier.fillMaxWidth(), enabled = ready && !action.running) {
                Text(if (action.running) "正在提交…" else if (register) "注册" else "登录")
            }
            TextButton({ register = !register; action.reset() }, Modifier.align(Alignment.CenterHorizontally),
                enabled = !action.running) { Text(if (register) "已有账号，去登录" else "创建账号") }
        }
    }
}
