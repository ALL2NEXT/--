package cn.campus.library.data

data class User(
    val id: String, val studentNo: String, val nickname: String, val avatarUrl: String?,
    val college: String, val major: String, val role: String, val createdAt: Long,
)
data class Session(val user: User, val token: String, val expiresAt: Long)
data class Credentials(val studentNo: String, val password: String, val nickname: String? = null)
data class ProfileUpdate(val nickname: String, val avatarUrl: String?, val college: String, val major: String)
data class Category(val id: String, val name: String, val bookCount: Int)
data class Preferences(val categoryIds: List<String>)
data class Book(
    val id: String, val title: String, val author: String, val publisher: String, val isbn: String,
    val categoryId: String, val categoryName: String, val description: String, val location: String,
    val coverUrl: String?, val totalCopies: Int, val availableCopies: Int, val listed: Boolean,
    val tags: List<String>, val borrowCount: Int, val createdAt: Long,
)
data class BookDetail(
    val book: Book, val favorite: Boolean, val activeBorrowId: String?, val loanDays: Int, val similar: List<Book>,
)
data class Recommendation(val book: Book, val reason: String, val score: Double)
data class HomeData(
    val recommended: List<Recommendation>, val categories: List<Category>,
    val popular: List<Book>, val recent: List<Book>, val upcoming: List<Loan>,
)
data class Page<T>(val items: List<T>, val page: Int, val pageSize: Int, val hasMore: Boolean)
data class Loan(
    val id: String, val book: Book, val borrowedAt: Long, val dueAt: Long, val returnedAt: Long?,
    val status: String, val remainingDays: Int, val renewals: Int, val renewalLimit: Int,
    val renewalDays: Int, val canRenew: Boolean,
)
data class BookRequest(val bookId: String)
data class ViewRequest(val bookId: String, val kind: String = "view")
data class FavoriteResult(val favorite: Boolean)
data class ReminderSettings(val enabled: Boolean, val stages: List<Int>)
data class ReminderDemo(val borrowId: String, val stage: Int)
data class Notice(
    val id: String, val borrowId: String, val dueAt: Long, val stage: Int, val title: String, val body: String,
    val createdAt: Long, val readAt: Long?, val resolvedAt: Long?,
)
data class Notices(val items: List<Notice>)
