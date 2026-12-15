package com.zoka.zkapriv.ui.quantic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zoka.zkapriv.network.quantic.QuanticState
import com.zoka.zkapriv.ui.components.zkPulseAlpha
import com.zoka.zkapriv.ui.theme.InterFamily
import com.zoka.zkapriv.ui.theme.MonoFamily
import com.zoka.zkapriv.ui.theme.Zk
import kotlinx.coroutines.delay

/** En qué anda la lectura de la cadena: la usan el inicio y los dos paneles de la red. */
internal enum class SyncPhase { OutOfDate, Connecting, Syncing, Connected }

internal fun syncPhase(state: QuanticState): SyncPhase = when {
    state.error != null && !state.syncing -> SyncPhase.OutOfDate
    // Lejos de la punta la app lee por pasos de hasta mil bloques, y cada paso
    // ya trae la altura y la punta: desde el primero está leyendo, no
    // conectando, aunque todavía no haya terminado ninguna lectura completa.
    state.syncing && !state.inSync && state.tip > 0 -> SyncPhase.Syncing
    state.lastSyncMillis == 0L -> SyncPhase.Connecting
    !state.inSync -> SyncPhase.Syncing
    else -> SyncPhase.Connected
}

/**
 * Si el inicio muestra la línea de la lectura: mientras la billetera está atrás
 * de la punta, o mientras todavía no la conoce. Una billetera recién creada o
 * restaurada tiene 0 bloques de una punta de 0, y el motor la da por al día
 * hasta que baja el primer paso.
 */
internal fun homeSyncVisible(state: QuanticState): Boolean {
    val tipUnknown = state.tip <= 0 && state.lastSyncMillis == 0L
    return state.loaded && syncPhase(state) != SyncPhase.Connected && (!state.inSync || tipUnknown)
}

/** El avance de 0 a 1, que corre entre un paso y el siguiente en vez de saltar. */
@Composable
internal fun animatedSyncProgress(state: QuanticState): Float {
    val progress by animateFloatAsState(
        targetValue = if (state.inSync) 1f else state.progress,
        animationSpec = if (Zk.animations) tween(900, easing = FastOutSlowInEasing) else snap(),
        label = "sync-progress",
    )
    return progress
}

/** «47%» mientras lee, «100%» recién cuando el motor dice que llegó y «—» sin punta. */
internal fun syncPercent(state: QuanticState, progress: Float): String = when {
    state.tip <= 0 -> "—"
    state.inSync -> "100%"
    else -> "${(progress * 100).toInt().coerceIn(0, 99)}%"
}

/**
 * Bajo el saldo, solo mientras la billetera no llegó a la punta, porque hasta
 * ahí el saldo puede estar incompleto. Es una línea fina y gris con el punto
 * rosa latiendo, y al llegar dice «up to date» un momento antes de irse. Con la
 * billetera al día el inicio queda como siempre.
 */
@Composable
internal fun HomeSyncLine(state: QuanticState, modifier: Modifier = Modifier) {
    val c = Zk.colors
    val phase = syncPhase(state)
    val progress = animatedSyncProgress(state)
    val behind = homeSyncVisible(state)
    var shown by remember { mutableStateOf(behind) }
    LaunchedEffect(behind) {
        if (behind) shown = true else { delay(1_200); shown = false }
    }
    AnimatedVisibility(shown, modifier, enter = fadeIn(tween(300)), exit = fadeOut(tween(500))) {
        val warning = phase == SyncPhase.OutOfDate
        val done = phase == SyncPhase.Connected
        val withBar = state.tip > 0 && (phase == SyncPhase.Syncing || done)
        val label = when (phase) {
            SyncPhase.OutOfDate -> "OUT OF DATE · RETRYING"
            SyncPhase.Connecting -> "CONNECTING"
            SyncPhase.Syncing -> "SYNCING"
            SyncPhase.Connected -> "UP TO DATE"
        }
        val percent = syncPercent(state, progress)
        Row(
            Modifier.testTag("home-sync").semantics(mergeDescendants = true) {
                contentDescription = if (withBar) "${label.lowercase()} $percent" else label.lowercase()
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(6.dp).alpha(if (warning || done) 1f else zkPulseAlpha())
                .background(if (warning) c.warning else c.accent, CircleShape))
            Text(label, color = if (warning) c.warning else c.textMuted, fontFamily = InterFamily,
                fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 1.6.sp,
                maxLines = 1, softWrap = false)
            if (withBar) {
                Box(Modifier.width(64.dp).height(2.dp).clip(CircleShape).background(c.text.copy(alpha = 0.10f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f))
                        .background(c.text.copy(alpha = 0.72f), CircleShape))
                }
                Text(percent, color = c.textSoft, fontFamily = MonoFamily, fontSize = 10.sp, lineHeight = 13.sp,
                    maxLines = 1, softWrap = false)
            }
        }
    }
}
