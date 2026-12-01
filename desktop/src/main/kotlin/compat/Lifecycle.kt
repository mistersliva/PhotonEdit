package androidx.lifecycle

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

open class AndroidViewModel(private val app: Application) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Suppress("UNCHECKED_CAST") fun <T : Application> getApplication(): T = app as T
    protected open fun onCleared() = Unit
    fun close() { onCleared(); scope.cancel() }
}

val AndroidViewModel.viewModelScope: CoroutineScope get() = scope
