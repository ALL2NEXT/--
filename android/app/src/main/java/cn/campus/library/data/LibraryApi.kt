package cn.campus.library.data

import com.google.gson.JsonObject
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

data class ApiFailure(val code: String, val message: String)
data class Envelope<T>(val data: T?, val error: ApiFailure?)

interface LibraryApi {
    @POST("api/v1/auth/login") suspend fun login(@Body data: Credentials): Envelope<Session>
    @POST("api/v1/auth/register") suspend fun register(@Body data: Credentials): Envelope<Session>
    @POST("api/v1/auth/logout") suspend fun logout(): Envelope<JsonObject>
    @GET("api/v1/users/me") suspend fun me(): Envelope<User>
    @PATCH("api/v1/users/me") suspend fun updateProfile(@Body data: ProfileUpdate): Envelope<User>
    @GET("api/v1/users/me/preferences") suspend fun preferences(): Envelope<Preferences>
    @PUT("api/v1/users/me/preferences") suspend fun savePreferences(@Body data: Preferences): Envelope<Preferences>
    @GET("api/v1/recommendations/home") suspend fun home(): Envelope<HomeData>
    @GET("api/v1/categories") suspend fun categories(): Envelope<List<Category>>
    @GET("api/v1/books") suspend fun books(
        @Query("q") query: String, @Query("categoryId") category: String?, @Query("sort") sort: String,
        @Query("page") page: Int,
    ): Envelope<Page<Book>>
    @GET("api/v1/books/{id}") suspend fun book(@Path("id") id: String): Envelope<BookDetail>
    @PUT("api/v1/favorites/{id}") suspend fun favorite(@Path("id") id: String): Envelope<FavoriteResult>
    @DELETE("api/v1/favorites/{id}") suspend fun unfavorite(@Path("id") id: String): Envelope<FavoriteResult>
    @GET("api/v1/favorites") suspend fun favorites(@Query("page") page: Int): Envelope<Page<Book>>
    @POST("api/v1/behaviors") suspend fun recordView(@Body data: ViewRequest): Envelope<JsonObject>
    @GET("api/v1/behaviors/history") suspend fun history(@Query("page") page: Int): Envelope<Page<Book>>
    @GET("api/v1/borrows") suspend fun loans(
        @Query("status") status: String, @Query("page") page: Int,
    ): Envelope<Page<Loan>>
    @GET("api/v1/borrows/{id}") suspend fun loan(@Path("id") id: String): Envelope<Loan>
    @POST("api/v1/borrows") suspend fun borrow(
        @Header("Idempotency-Key") request: String, @Body data: BookRequest,
    ): Envelope<Loan>
    @POST("api/v1/borrows/{id}/{action}") suspend fun loanAction(
        @Header("Idempotency-Key") request: String, @Path("id") id: String, @Path("action") action: String,
    ): Envelope<Loan>
    @GET("api/v1/settings/reminders") suspend fun reminderSettings(): Envelope<ReminderSettings>
    @PUT("api/v1/settings/reminders") suspend fun saveReminders(@Body settings: ReminderSettings): Envelope<ReminderSettings>
    @GET("api/v1/notifications") suspend fun notices(@Query("page") page: Int): Envelope<Page<Notice>>
    @POST("api/v1/notifications/sync") suspend fun syncNotices(): Envelope<Notices>
    @POST("api/v1/notifications/{id}/read") suspend fun readNotice(@Path("id") id: String): Envelope<JsonObject>
    @POST("api/v1/notifications/debug") suspend fun demoNotice(@Body request: ReminderDemo): Envelope<Notice>
}
