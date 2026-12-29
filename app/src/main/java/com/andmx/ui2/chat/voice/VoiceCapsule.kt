package com.andmx.ui2.chat.voice

import androidx.compose.ui.draw.scale
import com.andmx.ui2.theme.WorkbenchDialog
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.m3.M3LoadingIndicator
import ui.feice.mochi.shape.MochiRoundedRectangle
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiMorphBox
import ui.feice.mochi.basic.MochiMorphBoxDefaults
import ui.feice.mochi.basic.MochiTaskProgressCard
import ui.feice.mochi.shape.MochiExpressiveShapes

@Composable
fun VoiceMicButton(state: VoiceCapsuleState) {
    val engine = remember(state, state.downloadPhase) { state.engine() }
    if (engine == VoiceEngine.NONE || state.phase != VoicePhase.IDLE) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) state.begin() else state.permissionDenied()
    }
    var offerDownload by remember(state) { mutableStateOf(false) }
    var useCurrentEngine by remember(state) { mutableStateOf(false) }
    fun record() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) state.begin() else launcher.launch(Manifest.permission.RECORD_AUDIO)
    }
    if (offerDownload) {
        WorkbenchDialog(
            onDismissRequest = { offerDownload = false },
            title = { Text(tr("语音输入")) },
            text = { Text(tr("启用离线转写需下载模型")) },
            confirmButton = {
                TextAction(onClick = {
                    offerDownload = false
                    state.startModelDownload()
                }) { Text(tr("下载离线模型（约75MB）")) }
            },
            dismissButton = {
                TextAction(onClick = {
                    offerDownload = false
                    useCurrentEngine = true
                    record()
                }) { Text(tr("继续录音")) }
            },
        )
    }
    ActionIcon(
        onClick = {
            if (!useCurrentEngine && state.canOfferModelDownload()) offerDownload = true else record()
        },
        modifier = Modifier.size(44.dp),
    ) {
        Icon(
            Icons.Outlined.Mic,
            contentDescription = tr("语音输入"),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun VoiceCapsuleBar(state: VoiceCapsuleState) {
    val motion = LocalMotion.current
    androidx.compose.runtime.LaunchedEffect(state, state.phase) {
        if (state.phase == VoicePhase.RECORDING) state.previewOffline()
    }
    if (state.preview.isNotBlank()) {
        val source = if (state.offlineRecording()) "最近 12 秒的离线预览" else "临时转写"
        Text("$source（首字 ${state.firstPreviewMs} ms）\n${state.preview}",
            style = MaterialTheme.typography.bodySmall, maxLines = 5, modifier = Modifier.fillMaxWidth().padding(8.dp))
    }
    AnimatedVisibility(
        visible = state.phase != VoicePhase.IDLE,
        enter = motion.riseIn(Alignment.Bottom),
        exit = motion.riseOut(Alignment.Bottom),
    ) {
        when (state.phase) {
            VoicePhase.RECORDING -> RecordingCapsule(state)
            VoicePhase.TRANSCRIBING -> TranscribingCapsule(state)
            VoicePhase.IDLE -> Spacer(Modifier.size(0.dp))
        }
    }
    if (state.downloadPhase == WhisperDownloadPhase.DOWNLOADING) {
        ModelDownloadCapsule(state)
    }
    state.message?.let { msg ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                msg,
                style = MaterialTheme.typography.labelSmall,
                color = if (state.messageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .pressAction(onClick = state::dismissMessage),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, tr("关闭提示"), Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun RecordingCapsule(state: VoiceCapsuleState) {
    val motion = LocalMotion.current
    val pulse = if (motion.inkMs == 0) 1f else {
        val transition = rememberInfiniteTransition(label = "voicePulse")
        transition.animateFloat(
            initialValue = .78f,
            targetValue = 1f,
            animationSpec = motion.cursorPulse,
            label = "voicePulseScale",
        ).value
    }
    val error = MaterialTheme.colorScheme.error
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(MochiRoundedRectangle(16.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .scale(pulse)
                .border(
                    width = 2.dp,
                    color = error.copy(alpha = 0.6f + 0.4f * state.level),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(error),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            formatVoiceDuration(state.elapsedMs),
            style = MaterialTheme.typography.labelMedium,
            color = error,
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.weight(1f))
        TextAction(onClick = state::cancel) { Text("取消", color = error) }
        MochiMorphBox(
            shape = MochiExpressiveShapes.Square,
            pressedShape = MochiExpressiveShapes.Circle,
            onClick = state::stop,
            modifier = Modifier.size(40.dp),
            colors = MochiMorphBoxDefaults.colors(error, MaterialTheme.colorScheme.onError),
        ) {
            Icon(Icons.Outlined.Stop, tr("停止录音"), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onError)
        }
    }
}

@Composable
private fun ModelDownloadCapsule(state: VoiceCapsuleState) {
    LaunchedEffect(state) { state.downloadModel() }
    val fraction = state.downloadProgress.coerceIn(0f, 1f)
    MochiTaskProgressCard(
        title = tr("离线模型下载中"),
        progress = fraction,
        status = "${(fraction * 100).toInt()}%",
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun TranscribingCapsule(state: VoiceCapsuleState) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(MochiRoundedRectangle(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        M3LoadingIndicator(Modifier.size(20.dp), size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            tr("转写中…"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextAction(onClick = state::cancel) {
            Text(tr("取消"), style = MaterialTheme.typography.labelMedium)
        }
    }
}
