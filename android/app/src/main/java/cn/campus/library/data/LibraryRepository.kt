package cn.campus.library.data

import android.content.Context
import cn.campus.library.BuildConfig
import cn.campus.library.reminders.LibraryNotifier
import cn.campus.library.reminders.ReminderWork
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    is IOException -> "无法连接到服务器，请检查网络后重试"
    else -> "暂时无法处理，请重试"
}

class LibraryRepository(private val context: Context, private val notifier: LibraryNotifier) {
    private val gson = GsonBuilder().serializeNulls().create()
    private val store = SessionStore(context, gson)
    private val sessionLock = Mutex()
    internal val reminderLock = Mutex()
    private val requestIds = mutableMapOf<String, String>()
    @Volatile private var session: Session? = null
    private val authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val auth = authState.asStateFlow()
    private val dataVersion = MutableStateFlow(0)
    val changes = dataVersion.asStateFlow()

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = session?.token
        val isLogin = request.url.encodedPath.endsWith("/auth/login") || request.url.encodedPath.endsWith("/auth/register")
        val builder = request.newBuilder().header("User-Agent", "CampusLibrary/${BuildConfig.VERSION_NAME} (Android)")
        if (token != null && !isLogin) builder.header("Authorization", "Bearer " + token)
        chain.proceed(builder.build())
    }.build()
    private val api = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(client)
        .addConverterFactory(GsonConverterFactory.create(gson)).build().create(LibraryApi::class.java)

    suspend fun restore() = sessionLock.withLock {
        if (authState.value != AuthState.Loading) return@withLock
        val saved = try { store.load() } catch (_: IOException) { null }
        if (saved == null || saved.expiresAt <= System.currentTimeMillis()) {
            if (saved != null) store.clear()
            authState.value = AuthState.SignedOut
        } else {
            session = saved
            authState.value = AuthState.SignedIn(saved.user)
        }
    }

    suspend fun signIn(credentials: Credentials, register: Boolean) {
        val signedIn = request(authenticated = false) {
            if (register) api.register(credentials) else api.login(credentials)
        }
        sessionLock.withLock {
            store.save(signedIn)
            session = signedIn
            authState.value = AuthState.SignedIn(signedIn.user, register)
        }
        ReminderWork.start(context)
    }

    fun preferencesOffered() {
        authState.update { current ->
            if (current is AuthState.SignedIn) current.copy(choosePreferences = false) else current
        }
    }

    suspend fun signOut() = reminderLock.withLock {
        val previous = session?.token
        try {
            request { api.logout() }
        } catch (error: LibraryException) {
            if (error.status != 401) throw error
        }
        clearSession(previous)
        requestIds.clear()
    }

    private suspend fun clearSession(token: String?) = sessionLock.withLock {
        if (session?.token != token) return@withLock
        store.clear()
        session = null
        authState.value = AuthState.SignedOut
        notifier.cancelAll()
        ReminderWork.stop(context)
    }

    private suspend fun <T> request(authenticated: Boolean = true, send: suspend () -> Envelope<T>): T {
        val activeToken = session?.token
        return try {
            send().data ?: throw LibraryException(500, "EMPTY_RESPONSE", "服务器未返回有效数据")
        } catch (error: HttpException) {
            if (authenticated && error.code() == 401 && activeToken != null) clearSession(activeToken)
            val failure = try {
                error.response()?.errorBody()?.use { response ->
                    val node = JsonParser.parseString(response.string()).asJsonObject.getAsJsonObject("error")
                    gson.fromJson(node, ApiFailure::class.java)
                }
            } catch (_: Exception) { null }
            throw LibraryException(error.code(), failure?.code ?: "HTTP_ERROR",
                failure?.message ?: "服务暂时不可用，请重试")
        }
    }

    fun signedInUserId(): String? = session?.user?.id
    suspend fun home() = request { api.home() }
    suspend fun categories() = request { api.categories() }
    suspend fun books(query: String, category: String?, sort: String, page: Int) =
        request { api.books(query, category, sort, page) }
    suspend fun book(id: String) = request { api.book(id) }
    suspend fun viewed(id: String) {
        request { api.recordView(ViewRequest(id)) }
        invalidate()
    }
    suspend fun favorite(id: String, desired: Boolean): Boolean {
        val result = request { if (desired) api.favorite(id) else api.unfavorite(id) }.favorite
        invalidate()
        return result
    }
    suspend fun favorites(page: Int) = request { api.favorites(page) }
    suspend fun history(page: Int) = request { api.history(page) }
    suspend fun loans(returned: Boolean, page: Int) = request { api.loans(if (returned) "returned" else "active", page) }
    suspend fun loan(id: String) = request { api.loan(id) }
    suspend fun borrow(id: String) = loanMutation("borrow:" + id) { api.borrow(it, BookRequest(id)) }
    suspend fun renew(id: String) = loanMutation("renew:" + id) { api.loanAction(it, id, "renew") }
    suspend fun returnBook(id: String) = loanMutation("return:" + id) { api.loanAction(it, id, "return") }

    private suspend fun loanMutation(operation: String, send: suspend (String) -> Envelope<Loan>): Loan =
        reminderLock.withLock {
            val account = signedInUserId()
            val entry = account + ":" + operation
            val key = requestIds.getOrPut(entry) { UUID.randomUUID().toString() }
            val loan = try { request { send(key) } }
            catch (error: LibraryException) {
                if (error.status in 400..499) requestIds.remove(entry)
                throw error
            }
            requestIds.remove(entry)
            notifier.cancelLoan(loan.id)
            invalidate()
            ReminderWork.checkNow(context)
            loan
        }

    suspend fun profile() = refreshUser { api.me() }
    suspend fun updateProfile(profile: ProfileUpdate) = refreshUser { api.updateProfile(profile) }

    private suspend fun refreshUser(load: suspend () -> Envelope<User>): User {
        val previous = session?.token
        val user = request { load() }
        sessionLock.withLock {
            val current = session
            if (current != null && current.token == previous && current.user != user) {
                val updated = current.copy(user = user)
                store.save(updated)
                session = updated
                authState.update { if (it is AuthState.SignedIn) it.copy(user = user) else it }
            }
        }
        return user
    }

    suspend fun preferences() = request { api.preferences() }
    suspend fun savePreferences(ids: List<String>): Preferences {
        val saved = request { api.savePreferences(Preferences(ids)) }
        invalidate()
        return saved
    }
    suspend fun reminderSettings() = request { api.reminderSettings() }
    suspend fun saveReminders(settings: ReminderSettings) = reminderLock.withLock {
        val saved = request { api.saveReminders(settings) }
        notifier.keepStages(saved)
        ReminderWork.checkNow(context)
        saved
    }
    suspend fun notices(page: Int) = request { api.notices(page) }
    suspend fun read(id: String) { request { api.readNotice(id) } }
    internal suspend fun syncNotices() = request { api.syncNotices() }.items
    suspend fun sendDemo(id: String, stage: Int) = reminderLock.withLock {
        check(BuildConfig.DEBUG)
        val userId = signedInUserId() ?: return@withLock false
        notifier.post(request { api.demoNotice(ReminderDemo(id, stage)) }, userId)
    }

    private fun invalidate() { dataVersion.update { it + 1 } }
}
