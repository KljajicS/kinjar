package app.kinjar.data

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import app.kinjar.domain.BankApp
import dagger.hilt.android.AndroidEntryPoint
import java.lang.ref.WeakReference
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BankObservation(val postedAt: Long, val outcome: BankCapture)

data class ListenerStatus(
    val connected: Boolean = false,
    val scanAt: Long? = null,
    val scanFailed: Boolean = false,
    val last: Map<BankApp, BankObservation> = emptyMap(),
) {
    fun record(bank: BankApp, observation: BankObservation): ListenerStatus {
        val previous = last[bank]
        if (previous != null && previous.postedAt > observation.postedAt) return this
        return copy(last = last + (bank to observation))
    }
}

// Lifecycle callbacks and user actions run on the main thread. Never retain message content.
object BankListenerHealth {
    private val mutable = MutableStateFlow(ListenerStatus())
    val status = mutable.asStateFlow()
    private var listener = WeakReference<BankNotificationListener>(null)
    private var lastRequest: Long? = null

    fun allowed(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 27) {
        context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, BankNotificationListener::class.java))
    } else context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    fun check(context: Context, manual: Boolean = false) {
        val current = listener.get()
        if (current != null && !manual) return
        val now = SystemClock.elapsedRealtime()
        if (!manual && lastRequest?.let { now - it < 30_000 } == true) return
        if (!allowed(context)) return
        if (current != null) {
            current.scan()
            return
        }
        lastRequest = now
        try {
            NotificationListenerService.requestRebind(ComponentName(context, BankNotificationListener::class.java))
        } catch (_: RuntimeException) {
            mutable.update { it.copy(scanFailed = true) }
        }
    }

    internal fun connected(service: BankNotificationListener) {
        listener = WeakReference(service)
        mutable.update { it.copy(connected = true) }
        service.scan()
    }

    internal fun disconnected(service: BankNotificationListener) {
        if (listener.get() !== service) return
        listener.clear()
        mutable.update { it.copy(connected = false) }
        check(service)
    }

    internal fun scanned(success: Boolean) {
        mutable.update { it.copy(scanAt = System.currentTimeMillis(), scanFailed = !success) }
    }

    internal fun observed(bank: BankApp, observation: BankObservation) {
        mutable.update { it.record(bank, observation) }
    }
}

@AndroidEntryPoint
class BankNotificationListener : NotificationListenerService() {
    @Inject lateinit var inbox: BankInbox
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() = BankListenerHealth.connected(this)
    override fun onListenerDisconnected() = BankListenerHealth.disconnected(this)

    internal fun scan() {
        val active = try { activeNotifications } catch (_: RuntimeException) { null }
        BankListenerHealth.scanned(active != null)
        active?.forEach { capture(it, replay = true) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = capture(sbn, replay = false)

    private fun capture(sbn: StatusBarNotification, replay: Boolean) {
        val bank = BankApp.entries.firstOrNull { it.packageName == sbn.packageName } ?: return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        scope.launch {
            val result = try {
                val extras = notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                    ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
                inbox.capture(bank, sbn.key, sbn.postTime, title, body?.toString().orEmpty(), replay)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                BankCapture.FAILED
            }
            BankListenerHealth.observed(bank, BankObservation(sbn.postTime, result))
        }
    }

    override fun onDestroy() {
        BankListenerHealth.disconnected(this)
        scope.cancel()
        super.onDestroy()
    }
}
