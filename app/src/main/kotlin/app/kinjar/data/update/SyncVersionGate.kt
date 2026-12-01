package app.kinjar.data.update

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface UpdateEnvironment {
    var requiredRelease: UpdateManifest?
    val enabled: Boolean
    val versionCode: Long
    val versionName: String
    val sdk: Int
    suspend fun verify(file: File, release: UpdateManifest)
}

class SyncVersionUnconfirmed : IllegalStateException("Check for app updates before syncing")

class SyncVersionGate(private val source: UpdateSource, private val environment: UpdateEnvironment) {
    private val checks = Mutex()
    private val result = MutableStateFlow<UpdateManifest?>(null)
    val checkedRelease = result.asStateFlow()
    private fun allowed(release: UpdateManifest?) = !environment.enabled ||
        (release != null && release.versionCode <= environment.versionCode)

    val syncAllowed = result.map(::allowed).distinctUntilChanged()

    fun requireCurrent() {
        if (!allowed(result.value)) throw SyncVersionUnconfirmed()
    }

    suspend fun check(): UpdateManifest = refresh(pauseListeners = true)

    private suspend fun refresh(pauseListeners: Boolean): UpdateManifest = checks.withLock {
        if (pauseListeners) result.value = null
        try {
            val release = source.latest()
            environment.requiredRelease = release.takeIf { it.versionCode > environment.versionCode && it.minSdk <= environment.sdk }
            result.value = release
            release
        } catch (e: Exception) {
            result.value = null
            throw e
        }
    }

    suspend fun checkBeforeSync() {
        if (environment.enabled) refresh(pauseListeners = false)
        requireCurrent()
    }
}
