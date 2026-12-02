package cn.campus.library.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.campus.library.BuildConfig
import cn.campus.library.LibraryApplication
import cn.campus.library.reminders.CampusDates
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalWorkerSmokeTest {
    @Test fun registerAndManageLoanThroughUsbWorker() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("campusLocalWorker") == "true")
        require(BuildConfig.APPLICATION_ID.endsWith(".qa") && BuildConfig.API_BASE_URL.startsWith("http://127.0.0.1:")) {
            "Use the isolated .qa Debug app and the loopback Worker address."
        }
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as LibraryApplication
        val repository = app.repository
        val studentNo = "QA" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        repository.restore()
        repository.signIn(Credentials(studentNo, "CampusQa26!", "USB 验收"), register = true)
        try {
            val user = (repository.auth.value as AuthState.SignedIn).user
            assertEquals(studentNo, repository.profile().studentNo)
            repository.savePreferences(listOf("computer"))
            assertTrue(repository.home().recommended.any { it.book.categoryId == "computer" && "偏好" in it.reason })
            val book = repository.books("", "computer", "newest", 1).items.first()
            assertTrue(repository.favorite(book.id, true))

            val today = CampusDates.today()
            val loan = repository.registerLoan(Registration(book.id, today.toString(), today.plusDays(7).toString()))
            repository.synchronize()
            assertNotNull(repository.reminderState(user.id).first().lastSyncedAt)
            assertTrue(repository.activeLoans(user.id).first().any { it.id == loan.id })
            assertEquals(today.toString(), repository.updateDueDate(loan.id, today.toString()).dueDate)
            assertEquals(today.toString(), repository.returnLoan(loan.id, today.toString()).returnedDate)
            assertTrue(repository.activeLoans(user.id).first().none { it.id == loan.id })
            assertTrue(repository.returnedLoans(1).items.any { it.id == loan.id })
            repository.deleteLoan(loan.id)
            assertTrue(repository.returnedLoans(1).items.none { it.id == loan.id })
        } finally {
            repository.signOut()
        }
    }
}
