package app.kinjar.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kinjar.R
import app.kinjar.data.BankCapture
import app.kinjar.data.BankListenerHealth
import app.kinjar.ui.bank.label
import java.text.DateFormat
import java.util.Date

@Composable
internal fun BankDiagnosticsRow() {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingsRow(stringResource(R.string.bank_notifications), { open = true })
    if (!open) return

    val context = LocalContext.current
    var allowed by remember { mutableStateOf(BankListenerHealth.allowed(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = BankListenerHealth.allowed(context) }
    val status by BankListenerHealth.status.collectAsStateWithLifecycle()
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.bank_notifications)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(if (allowed) R.string.bank_access_on else R.string.bank_access_off))
                Text(stringResource(if (status.connected) R.string.bank_connected else R.string.bank_disconnected))
                if (status.scanFailed) Text(stringResource(R.string.bank_scan_failed))
                else status.scanAt?.let { Text(stringResource(R.string.bank_scanned, format.format(Date(it)))) }
                if (status.last.isEmpty()) Text(stringResource(R.string.bank_no_delivery))
                status.last.forEach { (bank, observation) ->
                    val outcome = when (observation.outcome) {
                        BankCapture.SAVED -> R.string.bank_captured
                        BankCapture.DUPLICATE -> R.string.bank_duplicate
                        BankCapture.FILTERED -> R.string.bank_filtered
                        BankCapture.UNREADABLE -> R.string.bank_unreadable
                        BankCapture.DISABLED -> R.string.bank_disabled
                        BankCapture.PAUSED -> R.string.bank_paused
                        BankCapture.FAILED -> R.string.bank_capture_failed
                    }
                    Text(stringResource(R.string.bank_last_delivery, stringResource(bank.label()),
                        format.format(Date(observation.postedAt)), stringResource(outcome)))
                }
                Text(stringResource(R.string.bank_check_hint))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (allowed) BankListenerHealth.check(context, manual = true)
                else context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) {
                Text(stringResource(if (!allowed) R.string.bank_grant_access else if (status.connected)
                    R.string.bank_check_now else R.string.bank_reconnect))
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.add_close)) } },
    )
}
