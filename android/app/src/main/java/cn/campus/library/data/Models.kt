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
    val coverUrl: String?, val listed: Boolean,
    val tags: List<String>, val borrowCount: Int, val createdAt: Long,
)
data class BookDetail(
    val book: Book, val favorite: Boolean, val activeBorrowId: String?, val similar: List<Book>,
)
data class Recommendation(val book: Book, val reason: String, val score: Double)
data class HomeData(
    val recommended: List<Recommendation>, val categories: List<Category>,
    val popular: List<Book>,
)
data class Page<T>(val items: List<T>, val page: Int, val pageSize: Int, val hasMore: Boolean)
data class Loan(
    val id: String, val userId: String, val book: Book, val borrowedDate: String, val dueDate: String,
    val returnedDate: String?, val createdAt: Long, val updatedAt: Long,
)
data class Registration(val bookId: String, val borrowedDate: String, val dueDate: String)
data class DueDateUpdate(val dueDate: String)
data class ReturnDateUpdate(val returnedDate: String)
data class ViewRequest(val bookId: String, val kind: String = "view")
data class FavoriteResult(val favorite: Boolean)
data class ReminderSettings(val enabled: Boolean, val stages: List<Int>)
data class LoanSnapshot(val loans: List<Loan>, val settings: ReminderSettings)
