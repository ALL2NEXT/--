package cn.campus.library

import android.app.Application
import androidx.room.Room
import cn.campus.library.data.LibraryRepository
import cn.campus.library.reminders.LibraryNotifier
import cn.campus.library.reminders.ReminderDatabase

class LibraryApplication : Application() {
    val notifier by lazy { LibraryNotifier(this) }
    val repository by lazy { LibraryRepository(this, notifier) }
    val ledger by lazy {
        Room.databaseBuilder(this, ReminderDatabase::class.java, "borrow-reminders.db").build().ledger()
    }
}
