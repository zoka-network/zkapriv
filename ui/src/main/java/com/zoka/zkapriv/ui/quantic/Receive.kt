package com.zoka.zkapriv.ui.quantic

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.withFrameNanos
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zoka.zkapriv.network.nativebridge.ZokaStark
import com.zoka.zkapriv.network.quantic.WalletAddress
import com.zoka.zkapriv.security.vault.QuanticVault
import com.zoka.zkapriv.ui.components.CopyButton
import com.zoka.zkapriv.ui.components.HintText
import com.zoka.zkapriv.ui.components.MonoText
import com.zoka.zkapriv.ui.components.Notice
import com.zoka.zkapriv.ui.components.Panel
import com.zoka.zkapriv.ui.components.Pill
import com.zoka.zkapriv.ui.components.Segmented
import com.zoka.zkapriv.ui.components.ZButton
import com.zoka.zkapriv.ui.components.ZButtonSize
import com.zoka.zkapriv.ui.components.ZButtonText
import com.zoka.zkapriv.ui.components.ZButtonVariant
import com.zoka.zkapriv.ui.components.ZChip
import com.zoka.zkapriv.ui.components.ZLabel
import com.zoka.zkapriv.ui.components.ZSheet
import com.zoka.zkapriv.ui.components.ZkAnimatedSwap
import com.zoka.zkapriv.ui.components.ZkQrCode
import com.zoka.zkapriv.ui.components.ZkTone
import com.zoka.zkapriv.ui.components.middleTruncated
import com.zoka.zkapriv.ui.qrscanner.MultiPartQr
import com.zoka.zkapriv.ui.theme.Zk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Recibir: una sola tarjeta con el QR de la dirección elegida y, arriba, una
 * fila de pastillas para pasar de la principal a las otras (hasta siete más).
 * Cada una tiene su forma corta (57 caracteres, un QR común) y la completa
 * (unos 1760) en un QR de varias partes que ZSilent y ZKAPriv leen. La corta
 * sirve cuando la red conoce la completa: la app la publica sola.
 */
@Composable
fun ReceiveScreen(vm: WalletViewModel, onBack: (() -> Unit)? = null) {
    ZkScreen(title = "Receive", onBack = onBack) { ReceivePanel(vm) }
}

/** Receive sin el marco de pantalla: la pantalla y la hoja de la barra lo comparten. */
@Composable
internal fun ColumnScope.ReceivePanel(vm: WalletViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val walletId by vm.activeWallet.collectAsState()
    val state by vm.state.collectAsState()
    val sendState by vm.sendState.collectAsState()
    val loaded by vm.addresses.collectAsState()
    // Ni la elección ni un alta en curso sobreviven al cambio de billetera.
    key(walletId) {
        // La principal se sabe sin leer el estado: se muestra enseguida.
        val main = remember { WalletAddress(0, vm.shortAddress(), vm.fullAddress(), published = false) }
        val addresses = loaded.ifEmpty { listOf(main.copy(published = state.addressPublished)) }
        var selected by rememberSaveable { mutableIntStateOf(0) }
        var adding by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var addedWithHistory by remember { mutableStateOf<Int?>(null) }
        var rescanning by remember { mutableStateOf(false) }
        var rescanError by remember { mutableStateOf<String?>(null) }
        val hasPending = state.pendingTxid != null || sendState.running
        ReceiveBody(
            addresses = addresses,
            selected = selected,
            adding = adding,
            error = error,
            onSelect = { selected = it },
            onAdd = {
                adding = true
                error = null
                scope.launch {
                    vm.addAddress()
                        .onSuccess { added ->
                            selected = added.index
                            val snapshot = vm.state.value
                            if (snapshot.height > 0 || snapshot.history.isNotEmpty()) {
                                rescanError = null
                                addedWithHistory = added.index
                            }
                        }
                        .onFailure { error = "Could not add an address. Try again." }
                    adding = false
                }
            },
            onShare = { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, "Share address"))
            },
            addedWithHistory = addedWithHistory,
            hasPending = hasPending,
            rescanning = rescanning,
            rescanError = rescanError,
            onDismissAdded = {
                addedWithHistory = null
                rescanError = null
            },
            onRescan = {
                rescanning = true
                rescanError = null
                vm.rescan { result ->
                    rescanning = false
                    result
                        .onSuccess { addedWithHistory = null }
                        .onFailure { rescanError = it.message ?: "Could not start the rescan. Try again." }
                }
            },
        )
    }
}

/** La pantalla sin estado de la billetera: también la dibuja la vista de diseño. */
@Composable
internal fun ReceiveContent(
    addresses: List<WalletAddress>,
    selected: Int,
    adding: Boolean,
    error: String?,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onShare: (String) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    ZkScreen(title = "Receive", onBack = onBack) {
        ReceiveBody(addresses, selected, adding, error, onSelect, onAdd, onShare)
    }
}

/** Chips, QR, estado y botones; también va dentro de la hoja de la barra. */
@Composable
internal fun ColumnScope.ReceiveBody(
    addresses: List<WalletAddress>,
    selected: Int,
    adding: Boolean,
    error: String?,
    onSelect: (Int) -> Unit,
    onAdd: () -> Unit,
    onShare: (String) -> Unit,
    addedWithHistory: Int? = null,
    hasPending: Boolean = false,
    rescanning: Boolean = false,
    rescanError: String? = null,
    onDismissAdded: () -> Unit = {},
    onRescan: () -> Unit = {},
) {
    val current = addresses.firstOrNull { it.index == selected } ?: addresses.first()
    // En la mainnet: «Address» (la ZQ…) y «Full key» (la ZQKEY…).
    val tabs = listOf(ZokaStark.SHORT_NAME, if (ZokaStark.MAINNET) "Full key" else "Full")
    var which by rememberSaveable { mutableStateOf(tabs[0]) }
    var askNew by remember { mutableStateOf(false) }
    val short = which == tabs[0]
    val shown = if (short) current.short else current.full
    val extras = addresses.count { it.index > 0 }

    AddressChips(
        addresses = addresses,
        selected = current.index,
        canAdd = extras < QuanticVault.MAX_EXTRA_ADDRESSES,
        adding = adding,
        onSelect = onSelect,
        onNew = { askNew = true },
    )
    Panel(contentPadding = PaddingValues(20.dp), gap = 14.dp, hero = true) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // En un teléfono angosto el QR se achica en vez de salirse.
            val side = if (maxWidth < QR_SIDE) maxWidth else QR_SIDE
            // El QR que sale se dibuja con su propio valor, no con el nuevo.
            ZkAnimatedSwap(short to shown) { (isShort, value) ->
                if (isShort) ZkQrCode(value, boxSize = side) else AnimatedMultiPartQr(value, side)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ZLabel(if (current.index == 0) "Main address" else "Address #${current.index}")
            MonoText(middleTruncated(shown, head = 16, tail = 12))
        }
        // El ID sale siempre de la corta, aunque se muestre la completa: es
        // lo que quien te paga ve en su revisión.
        ZokaIdRow(current.short)
        AddressStatus(current.published, short)
        Segmented(tabs, which, { which = it }, Modifier.fillMaxWidth())
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CopyButton(shown, Modifier.weight(1f), variant = ZButtonVariant.Primary, size = ZButtonSize.Large)
        ZButton({ onShare(shown) }, Modifier.weight(1f), ZButtonVariant.Secondary, ZButtonSize.Large) {
            Icon(Icons.Outlined.Share, null, tint = LocalContentColor.current, modifier = Modifier.size(15.dp))
            ZButtonText("Share")
        }
    }
    error?.let { Notice(it, tone = ZkTone.Err) }


    if (askNew) {
        NewAddressSheet(
            extras = extras,
            onCreate = {
                askNew = false
                onAdd()
            },
            onDismiss = { askNew = false },
        )
    }

    addedWithHistory?.let { index ->
        AddedAddressRescanSheet(
            index = index,
            hasPending = hasPending,
            rescanning = rescanning,
            error = rescanError,
            onRescan = onRescan,
            onDismiss = onDismissAdded,
        )
    }
}

/** `Main · #1 · #2 … · New`: la fila se desliza si no entra. */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun AddressChips(
    addresses: List<WalletAddress>,
    selected: Int,
    canAdd: Boolean,
    adding: Boolean,
    onSelect: (Int) -> Unit,
    onNew: () -> Unit,
) {
    val scroll = rememberScrollState()
    val selectedChip = remember { BringIntoViewRequester() }
    // Siempre se ve la elegida, incluso al volver con varias direcciones.
    LaunchedEffect(selected, addresses.size) {
        withFrameNanos { }
        selectedChip.bringIntoView()
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        addresses.forEach { address ->
            ZChip(
                text = if (address.index == 0) "Main" else "#${address.index}",
                onClick = { onSelect(address.index) },
                selected = address.index == selected,
                modifier = if (address.index == selected) Modifier.bringIntoViewRequester(selectedChip) else Modifier,
            )
        }
        if (canAdd) {
            ZChip(
                text = if (adding) "Adding…" else "New",
                onClick = onNew,
                enabled = !adding,
                role = Role.Button,
                leading = {
                    Icon(Icons.Outlined.Add, null, tint = LocalContentColor.current, modifier = Modifier.size(14.dp))
                },
            )
        }
    }
}

/** Si la red ya conoce la corta. La completa sirve siempre. */
@Composable
private fun AddressStatus(published: Boolean, short: Boolean) {
    val activating = short && !published
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(pulsing = activating, color = if (activating) Zk.colors.warning else Zk.colors.accent)
            Text(
                when {
                    !short -> "Works without the directory"
                    published -> "Ready to receive"
                    else -> "Activating…"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Zk.colors.textSoft,
            )
        }
        when {
            !short -> HintText("Scan it with ZKAPriv or ZSilent: the parts can come in any order.")
            !published -> HintText(
                if (ZokaStark.MAINNET) "The network is learning this address. The full key already works."
                else "The network is learning this short address. The full one already works.",
            )
        }
    }
}

/** Crear una dirección no se deshace: se explica y se confirma en una hoja. */
@Composable
private fun NewAddressSheet(extras: Int, onCreate: () -> Unit, onDismiss: () -> Unit) {
    ZSheet(onDismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "New address",
                style = MaterialTheme.typography.titleLarge,
                color = Zk.colors.text,
                modifier = Modifier.weight(1f),
            )
            Pill("$extras of ${QuanticVault.MAX_EXTRA_ADDRESSES}")
        }
        Text(
            "A different address for each person who pays you: they cannot tell it is the same wallet. " +
                "Everything arrives in this balance.",
            style = MaterialTheme.typography.bodyMedium,
            color = Zk.colors.textMuted,
        )
        HintText("Create it before giving it out. Older payments sent to it only appear after reading from block 1.")
        ZButton(onCreate, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large) {
            ZButtonText("Create address")
        }
        ZButton(onDismiss, Modifier.fillMaxWidth(), ZButtonVariant.Ghost) { ZButtonText("Cancel") }
    }
}

/** Shown after adding an address to a wallet that has already scanned blocks. */
@Composable
private fun AddedAddressRescanSheet(
    index: Int,
    hasPending: Boolean,
    rescanning: Boolean,
    error: String?,
    onRescan: () -> Unit,
    onDismiss: () -> Unit,
) {
    ZSheet(onDismiss = { if (!rescanning) onDismiss() }) {
        Text("Address #$index added", style = MaterialTheme.typography.titleLarge, color = Zk.colors.text)
        if (hasPending) {
            Notice(
                "Older payments sent to this address only appear after reading the chain again from block 1. " +
                    "Wait until your pending payment is mined or expires before rescanning.",
                tone = ZkTone.Warn,
            )
            ZButton(onDismiss, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large) {
                ZButtonText("Got it")
            }
        } else {
            Text(
                "Older payments sent to this address before now only appear if you read the chain again from block 1.",
                style = MaterialTheme.typography.bodyMedium,
                color = Zk.colors.textMuted,
            )
            HintText("New payments sent after this block are found automatically.")
            error?.let { Notice(it, tone = ZkTone.Err) }
            ZButton(onRescan, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large, enabled = !rescanning) {
                ZButtonText(if (rescanning) "Starting…" else "Rescan from block 1")
            }
            ZButton(onDismiss, Modifier.fillMaxWidth(), ZButtonVariant.Ghost, enabled = !rescanning) {
                ZButtonText("Not now")
            }
        }
    }
}

/** Lado del QR cuando la pantalla lo permite. */
private val QR_SIDE = 232.dp

/** Las partes del QR en ciclo; sin animaciones, se pasan a mano. */
@Composable
private fun AnimatedMultiPartQr(text: String, side: Dp) {
    val parts = remember(text) { MultiPartQr.split(text) }
    var index by remember(text) { mutableIntStateOf(0) }
    val animate = Zk.animations
    LaunchedEffect(parts, animate) {
        while (animate && parts.size > 1) {
            delay(500)
            index = (index + 1) % parts.size
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ZkQrCode(parts[index], boxSize = side)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!animate && parts.size > 1) {
                ZButton({ index = (index + parts.size - 1) % parts.size }, size = ZButtonSize.Small) { ZButtonText("Previous") }
            }
            Text("Part ${index + 1} of ${parts.size}", style = Zk.text.mono, color = Zk.colors.textMuted)
            if (!animate && parts.size > 1) {
                ZButton({ index = (index + 1) % parts.size }, size = ZButtonSize.Small) { ZButtonText("Next") }
            }
        }
    }
}
