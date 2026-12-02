package cn.campus.library

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import cn.campus.library.reminders.LoanLink
import cn.campus.library.ui.LibraryRoot
import cn.campus.library.ui.LibraryTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val link = MutableStateFlow<LoanLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) acceptLink(intent)
        val app = application as LibraryApplication
        setContent {
            val pending by link.collectAsStateWithLifecycle()
            LibraryTheme { LibraryRoot(app, pending) { link.value = null } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        acceptLink(intent)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { (application as LibraryApplication).repository.onForeground() }
    }

    private fun acceptLink(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "campus-library" || uri.host != "borrow") return
        val loan = uri.pathSegments.getOrNull(0)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) } ?: return
        val account = intent.getStringExtra("userId") ?: return
        link.value = LoanLink(account, loan)
    }
}
