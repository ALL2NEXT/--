package cn.campus.library.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.campus.library.data.Page
import cn.campus.library.data.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class Resource<T>(val data: T? = null, val loading: Boolean = true, val error: String? = null)

class ResourceModel<T>(initial: T?, private val loader: suspend () -> T) : ViewModel() {
    private val current = MutableStateFlow(Resource(data = initial))
    val state = current.asStateFlow()
    private var job: Job? = null

    init { refresh() }

    fun refresh(quiet: Boolean = false) {
        job?.cancel()
        current.value = current.value.copy(loading = !quiet || current.value.data == null, error = null)
        job = viewModelScope.launch {
            try {
                current.value = Resource(data = loader(), loading = false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                current.value = current.value.copy(loading = false, error = readableError(error))
            }
        }
    }

    fun replace(data: T) {
        job?.cancel()
        current.value = Resource(data = data, loading = false)
    }
}

data class PageState<T>(
    val items: List<T> = emptyList(), val page: Int = 0, val hasMore: Boolean = false,
    val loading: Boolean = true, val appending: Boolean = false, val error: String? = null,
    val appendError: String? = null,
)

class PageModel<F, T>(initial: F, private val loader: suspend (F, Int) -> Page<T>) : ViewModel() {
    private val current = MutableStateFlow(PageState<T>())
    val state = current.asStateFlow()
    private val selected = MutableStateFlow(initial)
    val filter = selected.asStateFlow()
    private var job: Job? = null

    init { load(1) }

    fun select(filter: F, debounce: Boolean = false) {
        if (filter == selected.value) return
        selected.value = filter
        current.value = PageState()
        load(1, debounce = debounce)
    }

    fun refresh(quiet: Boolean = false) = load(1, quiet = quiet)

    fun more() {
        val snapshot = current.value
        if (!snapshot.loading && !snapshot.appending && snapshot.hasMore) load(snapshot.page + 1)
    }

    private fun load(number: Int, quiet: Boolean = false, debounce: Boolean = false) {
        job?.cancel()
        val snapshot = current.value
        current.value = snapshot.copy(loading = number == 1 && (!quiet || snapshot.page == 0),
            appending = number > 1, error = null, appendError = null)
        val filter = selected.value
        job = viewModelScope.launch {
            if (debounce) delay(330)
            try {
                val result = loader(filter, number)
                val items = if (number > 1) snapshot.items + result.items else result.items
                current.value = PageState(items, result.page, result.hasMore, loading = false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val message = readableError(error)
                current.value = snapshot.copy(loading = false, appending = false,
                    error = message.takeIf { number == 1 }, appendError = message.takeIf { number > 1 })
            }
        }
    }
}
