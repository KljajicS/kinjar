package app.kinjar.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.kinjar.R
import app.kinjar.ui.theme.BodyStyle
import app.kinjar.ui.theme.CaptionStyle
import app.kinjar.ui.theme.LocalColors
import app.kinjar.ui.theme.PrimaryButton
import app.kinjar.ui.theme.TitleStyle
import app.kinjar.ui.theme.mono
import java.io.File
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun UpdateHost(vm: UpdateViewModel, onInstall: (File) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.state.map { it.handoff }.distinctUntilChanged().collect { file ->
                if (file != null) vm.consumeHandoff()?.let(onInstall)
            }
        }
    }
    if (!state.visible) return
    val release = state.release
    val c = LocalColors.current
    Dialog(
        onDismissRequest = vm::dismiss,
        properties = DialogProperties(
            dismissOnBackPress = state.release == null,
            dismissOnClickOutside = state.release == null,
        ),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = if (c.dark) c.surface2 else c.bg,
            contentColor = c.text,
            border = BorderStroke(1.dp, c.border),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).background(c.primarySoft, RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_launcher_fg), null, Modifier.size(44.dp), tint = c.primary)
                    }
                    Text(stringResource(if (release == null) R.string.update_title else R.string.update_required_title),
                        style = TitleStyle.copy(lineHeight = 30.sp))
                }
                if (release == null) Text(stringResource(R.string.update_current_version, vm.currentVersion), color = c.muted)
                else {
                    Text(stringResource(R.string.update_available), style = BodyStyle.copy(lineHeight = 21.sp), color = c.muted)
                    Row(
                        Modifier.fillMaxWidth().background(c.primarySoft, RoundedCornerShape(14.dp)).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        VersionLabel(R.string.update_installed_label, vm.currentVersion, c.text, Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(18.dp), tint = c.muted)
                        VersionLabel(R.string.update_required_label, release.versionName, c.primary, Modifier.weight(1f))
                    }
                }
                when {
                    state.checking -> Text(stringResource(R.string.update_checking))
                    state.verifying -> Text(stringResource(R.string.update_verifying))
                    state.downloading -> {
                        val total = state.release?.sizeBytes ?: 1L
                        val progress = (state.downloadedBytes.toFloat() / total).coerceIn(0f, 1f)
                        Text(stringResource(R.string.update_downloading, (progress * 100).toInt()))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    state.ready -> Text(stringResource(R.string.update_ready))
                }
                state.notice?.let { Text(stringResource(it.message())) }
                when {
                    state.busy -> Unit
                    state.ready -> PrimaryButton(stringResource(R.string.update_install), onClick = vm::install)
                    release != null -> PrimaryButton(stringResource(R.string.update_download), onClick = vm::download)
                    state.notice == UpdateNotice.CHECK_FAILED -> PrimaryButton(stringResource(R.string.update_retry), onClick = vm::check)
                }
                if (state.downloading || state.verifying) TextButton(onClick = vm::cancelDownload, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.update_cancel))
                } else if (release == null) TextButton(onClick = vm::dismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.update_close))
                }
            }
        }
    }
}

@Composable
private fun VersionLabel(label: Int, version: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(label), style = CaptionStyle, color = LocalColors.current.muted)
        Text(version, style = mono(21), color = color)
    }
}

private fun UpdateNotice.message(): Int = when (this) {
    UpdateNotice.CURRENT -> R.string.update_current
    UpdateNotice.CHECK_FAILED -> R.string.update_check_failed
    UpdateNotice.INCOMPATIBLE -> R.string.update_incompatible
    UpdateNotice.DOWNLOAD_FAILED -> R.string.update_download_failed
    UpdateNotice.VERIFY_FAILED -> R.string.update_verify_failed
    UpdateNotice.PERMISSION_REQUIRED -> R.string.update_permission_required
    UpdateNotice.INSTALL_FAILED -> R.string.update_install_failed
}
