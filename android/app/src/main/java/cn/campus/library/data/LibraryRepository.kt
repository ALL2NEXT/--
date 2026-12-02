package cn.campus.library.data

import android.content.Context
import androidx.room.withTransaction
import cn.campus.library.BuildConfig
import cn.campus.library.reminders.CachedLoan
import cn.campus.library.reminders.CampusDates
import cn.campus.library.reminders.LibraryNotifier
import cn.campus.library.reminders.ReminderDatabase
import cn.campus.library.reminders.ReminderState
import cn.campus.library.reminders.ReminderWork
import cn.campus.library.reminders.deliverReminders
import cn.campus.library.reminders.planReminder
import cn.campus.library.reminders.reminderStages
import cn.campus.library.reminders.validReminderIds
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val user: User, val choosePreferences: Boolean = false) : AuthState
}

class LibraryException(val status: Int, val code: String, message: String) : IOException(message)

fun readableError(error: Exception): String = when (error) {
    is LibraryException -> error.message ?: "操作失败，请重试"
    is UnknownHostException -> "无法解析服务地址，请检查网络和服务域名"
    is SSLException -> "无法验证服务的 HTTPS 连接，请检查系统时间和服务证书"
    is SocketTimeoutException -> "连接服务器超时，请检查网络后重试"
    is ConnectException -> "无法连到服务端口，请检查网络和服务是否运行"
    is IOException -> "无法连接到服务器，请检查网络后重试"
    else -> "暂时无法处理，请重试"
}

class LibraryRepository(
    private val context: Context, private val notifier: LibraryNotifier, private val database: ReminderDatabase,
) {
    private class Account(var saved: Session, val api: LibraryApi) {
        val id = saved.user.id
        val registrations = mutableMapOf<Registration, String>()
    }

    private val gson = GsonBuilder().serializeNulls().create()
    private val store = SessionStore(context, gson)
    private val dao = database.reminders()
    // 网络同步与借阅修改串行执行。缓存提交、账号切换和通知发送由同一把锁保护。
    private val syncLock = Mutex()
    private val stateLock = Mutex()
    @Volatile private var session: Account? = null
    private val authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val auth = authState.asStateFlow()
    private val dataVersion = MutableStateFlow(0)
    val changes = dataVersion.asStateFlow()

    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).addInterceptor { chain ->
        val request = chain.request().newBuilder()
            .header("User-Agent", "CampusLibrary/${BuildConfig.VERSION_NAME} (Android)").build()
        chain.proceed(request)
    }.build()
    private val retrofit = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(client)
        .addConverterFactory(GsonConverterFactory.create(gson)).build()
    private val publicApi = retrofit.create(LibraryApi::class.java)

    private fun accountFor(saved: Session): Account {
        // 切换账号时，已发出的请求继续使用发起请求的令牌。
        val authenticated = client.newBuilder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer " + saved.token).build())
        }.build()
        return Account(saved, retrofit.newBuilder().client(authenticated).build().create(LibraryApi::class.java))
    }

    suspend fun restore() = stateLock.withLock {
        if (authState.value == AuthState.Loading) {
            val saved = try { store.load() } catch (_: IOException) { null }
            if (saved != null && saved.expiresAt > System.currentTimeMillis()) {
                session = accountFor(saved)
                authState.value = AuthState.SignedIn(saved.user)
            } else {
                if (saved != null) store.clear()
                authState.value = AuthState.SignedOut
                notifier.cancelAll()
                ReminderWork.stop(context)
            }
        }
        if (session?.saved?.expiresAt?.let { it <= System.currentTimeMillis() } == true) clearSessionLocked()
    }

    suspend fun onForeground() {
        restore()
        stateLock.withLock {
            if (session != null) ReminderWork.start(context)
        }
    }

    suspend fun signIn(credentials: Credentials, register: Boolean) {
        val saved = response(null) {
            if (register) publicApi.register(credentials) else publicApi.login(credentials)
        }
        stateLock.withLock {
            store.save(saved)
            notifier.cancelAll()
            ReminderWork.stop(context)
            session = accountFor(saved)
            authState.value = AuthState.SignedIn(saved.user, register)
            ReminderWork.start(context)
        }
    }

    fun preferencesOffered() {
        authState.update { current ->
            if (current is AuthState.SignedIn) current.copy(choosePreferences = false) else current
        }
    }

    suspend fun signOut() {
        val previous = stateLock.withLock {
            val account = session ?: return
            clearSessionLocked()
            account
        }
        // 本机可离线退出账号，服务器可达时撤销原会话令牌。
        withContext(NonCancellable) {
            try { response(null) { previous.api.logout() } } catch (_: IOException) { }
        }
    }

    private suspend fun clearSessionLocked() {
        store.clear()
        session = null
        authState.value = AuthState.SignedOut
        notifier.cancelAll()
        ReminderWork.stop(context)
    }

    private fun requireAccount(): Account =
        session ?: throw LibraryException(401, "UNAUTHORIZED", "请重新登录")

    private fun ensureCurrent(account: Account) {
        if (session !== account) throw LibraryException(401, "ACCOUNT_CHANGED", "当前登录账号已切换")
    }

    private suspend fun <T> response(account: Account?, send: suspend () -> Envelope<T>): T {
        return try {
            val result = send().data ?: throw LibraryException(500, "EMPTY_RESPONSE", "服务器未返回有效数据")
            if (account != null) ensureCurrent(account)
            result
        } catch (error: HttpException) {
            if (error.code() == 401 && account != null) stateLock.withLock {
                if (session === account) clearSessionLocked()
            }
            val failure = try {
                error.response()?.errorBody()?.use { body ->
                    val node = JsonParser.parseString(body.string()).asJsonObject.getAsJsonObject("error")
                    gson.fromJson(node, ApiFailure::class.java)
                }
            } catch (_: Exception) { null }
            throw LibraryException(error.code(), failure?.code ?: "HTTP_ERROR",
                failure?.message ?: "服务暂时不可用，请重试")
        }
    }

    private suspend fun <T> request(send: suspend LibraryApi.() -> Envelope<T>): T {
        val account = requireAccount()
        return response(account) { account.api.send() }
    }

    suspend fun home() = request { home() }
    suspend fun categories() = request { categories() }
    suspend fun books(query: String, category: String?, sort: String, page: Int) =
        request { books(query, category, sort, page) }

    suspend fun book(id: String) = request { book(id) }
    suspend fun viewed(id: String) {
        request { recordView(ViewRequest(id)) }
        invalidate()
    }

    suspend fun favorite(id: String, desired: Boolean): Boolean {
        val result = request { if (desired) favorite(id) else unfavorite(id) }.favorite
        invalidate()
        return result
    }

    suspend fun favorites(page: Int) = request { favorites(page) }
    suspend fun returnedLoans(page: Int) = request { loans("returned", page) }

    fun activeLoans(account: String) = dao.observeLoans(account).map { rows -> rows.map { it.toLoan() } }
    fun reminderState(account: String) = dao.observeState(account).map { it ?: ReminderState(account) }

    suspend fun loan(id: String): Loan {
        val account = requireAccount()
        val cached = dao.loan(account.id, id)
        ensureCurrent(account)
        return cached?.toLoan() ?: response(account) { account.api.loan(id) }
    }

    suspend fun registerLoan(form: Registration) = saveLoan { account ->
        val key = account.registrations.getOrPut(form) { UUID.randomUUID().toString() }
        try {
            response(account) { account.api.registerLoan(key, form) }.also { account.registrations.remove(form) }
        } catch (error: LibraryException) {
            if (error.status in 400..499) account.registrations.remove(form)
            throw error
        }
    }

    suspend fun updateDueDate(id: String, date: String) = saveLoan { account ->
        response(account) { account.api.updateDueDate(id, DueDateUpdate(date)) }
    }

    suspend fun returnLoan(id: String, date: String) = saveLoan { account ->
        response(account) { account.api.returnLoan(id, ReturnDateUpdate(date)) }
    }

    private suspend fun saveLoan(send: suspend (Account) -> Loan) =
        mutateLoan(send) { loan, account ->
            if (loan.userId != account.id) throw LibraryException(500, "INVALID_LOAN", "服务返回的借阅记录不匹配")
            if (loan.returnedDate == null) dao.putLoans(listOf(loan.toCachedLoan()))
            else dao.removeLoan(account.id, loan.id)
        }

    suspend fun deleteLoan(id: String) = mutateLoan(
        send = { account -> response(account) { account.api.deleteLoan(id) } },
        updateCache = { _, account -> dao.removeLoan(account.id, id) },
    )

    private suspend fun <T> mutateLoan(send: suspend (Account) -> T, updateCache: suspend (T, Account) -> Unit): T =
        syncLock.withLock {
            val account = requireAccount()
            try {
                val result = send(account)
                withContext(NonCancellable) {
                    stateLock.withLock {
                        ensureCurrent(account)
                        updateCache(result, account)
                        reconcile(account.id)
                        invalidate()
                        ReminderWork.checkNow(context)
                    }
                }
                result
            } finally {
                withContext(NonCancellable) {
                    stateLock.withLock {
                        if (session === account) ReminderWork.syncNow(context)
                    }
                }
            }
        }

    suspend fun profile() = refreshUser { me() }
    suspend fun updateProfile(profile: ProfileUpdate) = refreshUser { updateProfile(profile) }

    private suspend fun refreshUser(load: suspend LibraryApi.() -> Envelope<User>): User {
        val account = requireAccount()
        val user = response(account) { account.api.load() }
        stateLock.withLock {
            if (session === account && account.saved.user != user) {
                val updated = account.saved.copy(user = user)
                store.save(updated)
                account.saved = updated
                authState.update { if (it is AuthState.SignedIn) it.copy(user = user) else it }
            }
        }
        return user
    }

    suspend fun preferences() = request { preferences() }
    suspend fun savePreferences(ids: List<String>): Preferences {
        val saved = request { savePreferences(Preferences(ids)) }
        invalidate()
        return saved
    }

    suspend fun saveReminders(settings: ReminderSettings) {
        val account = requireAccount()
        withContext(NonCancellable) {
            stateLock.withLock {
                ensureCurrent(account)
                val state = reminderStateOnce(account.id).withSettings(settings, pending = true)
                dao.putState(state)
                reconcile(account.id, state)
                ReminderWork.checkNow(context)
                ReminderWork.syncNow(context)
            }
        }
    }

    fun syncNow() { ReminderWork.syncNow(context) }

    internal suspend fun synchronize() = syncLock.withLock {
        restore()
        val account = session ?: return@withLock
        val pending = stateLock.withLock {
            ensureCurrent(account)
            reminderStateOnce(account.id).takeIf { it.settingsPending }?.settings
        }
        try {
            if (pending != null) response(account) { account.api.saveReminders(pending) }
            val snapshot = response(account) { account.api.snapshot() }
            val rows = snapshot.loans.map { loan ->
                if (loan.userId != account.id || loan.returnedDate != null) {
                    throw LibraryException(500, "INVALID_SNAPSHOT", "服务返回的借阅同步数据不匹配")
                }
                loan.toCachedLoan()
            }
            withContext(NonCancellable) {
                stateLock.withLock {
                    ensureCurrent(account)
                    val current = reminderStateOnce(account.id)
                    val next = if (current.settingsPending && current.settings != pending) current
                        else current.withSettings(snapshot.settings, pending = false)
                    val changed = dao.loans(account.id) != rows
                    database.withTransaction {
                        if (changed) {
                            dao.clearLoans(account.id)
                            dao.putLoans(rows)
                        }
                        dao.putState(next.copy(lastSyncedAt = System.currentTimeMillis(), syncFailed = false))
                    }
                    reconcile(account.id, next)
                    if (changed) invalidate()
                    ReminderWork.checkNow(context)
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            stateLock.withLock {
                if (session === account) dao.putState(reminderStateOnce(account.id).copy(syncFailed = true))
            }
            throw error
        }
    }

    internal suspend fun checkReminders() {
        restore()
        stateLock.withLock {
            val account = session ?: return@withLock
            val state = reminderStateOnce(account.id)
            val loans = dao.loans(account.id)
            val today = CampusDates.today()
            notifier.reconcile(account.id, validReminderIds(loans, state.settings, today))
            if (state.lastSyncedAt != null && state.enabled && notifier.allowed()) {
                deliverReminders(dao, account.id, loans, state.settings, today) { notice -> notifier.post(notice, account.id) }
            }
            notifier.updateGroup(account.id)
        }
    }

    suspend fun sendDemo(id: String, stage: Int) = stateLock.withLock {
        check(BuildConfig.DEBUG)
        val account = requireAccount()
        val loan = dao.loan(account.id, id) ?: return@withLock false
        if (stage !in reminderStages) return@withLock false
        val simulatedDate = LocalDate.parse(loan.dueDate).minusDays(stage.toLong())
        val notice = planReminder(loan.id, loan.title, loan.dueDate, simulatedDate, ReminderSettings(true, listOf(stage)))
        notice != null && notifier.post(notice, account.id, preview = true)
    }

    private suspend fun reconcile(account: String, state: ReminderState? = null) {
        val settings = (state ?: reminderStateOnce(account)).settings
        notifier.reconcile(account, validReminderIds(dao.loans(account), settings, CampusDates.today()))
        notifier.updateGroup(account)
    }

    private suspend fun reminderStateOnce(account: String) = dao.state(account) ?: ReminderState(account)
    private fun Loan.toCachedLoan() = CachedLoan(userId, id, book.title, gson.toJson(book), borrowedDate, dueDate, createdAt, updatedAt)
    private fun CachedLoan.toLoan() = Loan(id, userId, gson.fromJson(bookJson, Book::class.java),
        borrowedDate, dueDate, null, createdAt, updatedAt)

    private fun invalidate() { dataVersion.update { it + 1 } }
}
