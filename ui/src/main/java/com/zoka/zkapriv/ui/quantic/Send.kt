package com.zoka.zkapriv.ui.quantic

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.zoka.zkapriv.network.nativebridge.ZokaStark
import com.zoka.zkapriv.network.quantic.QuanticWallet
import com.zoka.zkapriv.network.quantic.QuanticWallet.Companion.formatZka
import com.zoka.zkapriv.ui.components.CopyableKeyValueRow
import com.zoka.zkapriv.ui.components.ErrorText
import com.zoka.zkapriv.ui.components.Eyebrow
import com.zoka.zkapriv.ui.components.HintText
import com.zoka.zkapriv.ui.components.KeyValueRow
import com.zoka.zkapriv.ui.components.Notice
import com.zoka.zkapriv.ui.components.Panel
import com.zoka.zkapriv.ui.components.Pill
import com.zoka.zkapriv.ui.components.SectionTitle
import com.zoka.zkapriv.ui.components.StepBars
import com.zoka.zkapriv.ui.components.ThinDivider
import com.zoka.zkapriv.ui.components.ZButton
import com.zoka.zkapriv.ui.components.ZButtonSize
import com.zoka.zkapriv.ui.components.ZButtonText
import com.zoka.zkapriv.ui.components.ZButtonVariant
import com.zoka.zkapriv.ui.components.ZChip
import com.zoka.zkapriv.ui.components.ZInput
import com.zoka.zkapriv.ui.components.ZLabel
import com.zoka.zkapriv.ui.components.ZkTone
import com.zoka.zkapriv.ui.components.middleTruncated
import com.zoka.zkapriv.ui.theme.Zk
import kotlinx.coroutines.delay
import org.json.JSONObject

internal enum class SendStep { Form, Review }

/** El memo viaja cifrado con el pago y tiene este tope. */
internal const val MAX_MEMO_BYTES = 512

/** Lo que trae un QR o un enlace: `zoka:<dirección>?amount=<monto>` o la dirección sola. */
fun parsePaymentText(text: String): Pair<String, String?> {
    val trimmed = text.trim().take(10_000)
    val body = if (trimmed.startsWith("zoka:", ignoreCase = true)) trimmed.substring(5) else trimmed
    val address = body.substringBefore('?').removePrefix("//").filterNot { it.isWhitespace() }
    val amount = body.substringAfter('?', "")
        .split('&')
        .firstOrNull { it.startsWith("amount=") }
        ?.removePrefix("amount=")
        ?.let { raw ->
            try {
                java.net.URLDecoder.decode(raw, "UTF-8")
            } catch (_: IllegalArgumentException) {
                raw
            }
        }
        ?.takeIf { it.isNotEmpty() }
    return address to amount
}

/** Lo que muestra el formulario de envío: lo arma [SendScreen] y la vista de diseño. */
internal data class SendFormState(
    val to: String = "",
    /** `short`, `full`, `integrated` (la de un exchange) o null si no es una dirección de esta red. */
    val kind: String? = null,
    /** El código de cliente de una dirección de exchange, que el motor escribe en el memo. */
    val tag: String? = null,
    /** Lo que le queda al memo: el código de cliente ocupa una parte. */
    val memoLimit: Int = MAX_MEMO_BYTES,
    /** La forma corta del destinatario: de ella sale su Zoka ID. */
    val short: String? = null,
    val amountText: String = "",
    /** El monto en átomos, o null si lo escrito no es un monto. */
    val amountAtoms: Long? = null,
    /** Why [amountText] was rejected, when non-blank and invalid. */
    val amountError: String? = null,
    /** Ya hay cotización para ese monto. */
    val quoted: Boolean = false,
    val enough: Boolean = false,
    val feeAtoms: Long = 0,
    val transactions: Int = 1,
    val memo: String = "",
    val spendableAtoms: Long = 0,
    val maxSendableAtoms: Long = 0,
    val maxSendableAllAtoms: Long = 0,
    val maxSendableAllTxs: Int = 0,
    val spendableNotes: Int = 0,
    /** Hay un pago anterior esperando bloque: no se manda otro. */
    val pending: Boolean = false,
) {
    val memoBytes: Int get() = memo.toByteArray(Charsets.UTF_8).size
    val canReview: Boolean
        get() = kind != null && (amountAtoms ?: 0) > 0 && enough && memoBytes <= memoLimit && !pending
}

internal fun shouldApplyIncomingPayment(step: SendStep, confirming: Boolean, idle: Boolean): Boolean =
    step == SendStep.Form && !confirming && idle

@Composable
fun SendScreen(
    vm: WalletViewModel,
    scanned: String?,
    onScan: () -> Unit,
    onDone: () -> Unit,
    onBack: (() -> Unit)? = null,
    onScannedHandled: () -> Unit = {},
) {
    val state by vm.state.collectAsState()
    val sending by vm.sendState.collectAsState()
    val clipboard = LocalClipboardManager.current
    var step by rememberSaveable { mutableStateOf(SendStep.Form) }
    // La confirmación no se guarda: si la app se bloquea con el pago a medio
    // confirmar, al abrirla vuelve a la revisión con todo lo escrito, y el
    // pago se confirma de nuevo (16/12/2026: el bloqueo lo borraba entero).
    var confirming by remember { mutableStateOf(false) }
    var to by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var memo by rememberSaveable { mutableStateOf("") }
    var quote by remember { mutableStateOf<JSONObject?>(null) }
    val view = LocalView.current
    DisposableEffect(sending.running) {
        val previous = view.keepScreenOn
        if (sending.running) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    val idle = !sending.running && sending.result == null && sending.error == null
    BackHandler(idle && (step != SendStep.Form || confirming)) {
        if (confirming) confirming = false else step = SendStep.Form
    }

    LaunchedEffect(scanned) {
        if (scanned != null) {
            // Never overwrite a payment under review, PIN confirmation or in
            // flight (bug bounty ZB-1DNRVV, 26/12/2026).
            if (shouldApplyIncomingPayment(step, confirming, idle)) {
                val (address, amount) = parsePaymentText(scanned)
                to = address
                if (amount != null) amountText = QuanticWallet.linkAmountToInput(amount)
            }
            onScannedHandled()
        }
    }

    val checked = remember(to) {
        if (to.isBlank()) null else runCatching { vm.checkAddress(to.trim()) }.getOrNull()
            ?.takeIf { it.optBoolean("valid") }
    }
    val kind = checked?.getString("kind")
    // La dirección de un exchange lleva un código de cliente: el motor lo
    // escribe al principio del memo, y le quita esos bytes a la nota.
    val tag = checked?.takeIf { kind == "integrated" }?.optString("tag")?.takeIf { it.isNotEmpty() }
    val memoLimit = if (tag == null) MAX_MEMO_BYTES else MAX_MEMO_BYTES - "zoka-tag:$tag\n".toByteArray(Charsets.UTF_8).size
    // De qué sale el Zoka ID del destinatario (docs/ZOKA-ID.md del nodo): la
    // corta en la testnet; en la mainnet la dirección entera con su código, así
    // un código cambiado cambia el ID. Un motor anterior solo trae la corta.
    val recipientShort = (checked?.optString("zoka_id_input")?.takeIf { it.isNotEmpty() }
        ?: checked?.optString("short"))?.takeIf { it.isNotEmpty() }
    val amountResult = if (amountText.isBlank()) null else QuanticWallet.parseZkaResult(amountText)
    val amount = amountResult?.getOrNull()
    LaunchedEffect(amount, state.height, state.spendableAtoms, state.reservedAtoms) {
        quote = null
        if (amount != null && amount > 0) {
            delay(250)
            quote = runCatching { vm.quote(amount) }.getOrNull()
        }
    }
    val form = SendFormState(
        to = to,
        kind = kind,
        tag = tag,
        memoLimit = memoLimit,
        short = recipientShort,
        amountText = amountText,
        amountAtoms = amount,
        amountError = amountResult?.exceptionOrNull()?.message,
        quoted = quote != null,
        enough = quote?.optBoolean("enough") == true,
        feeAtoms = quote?.optLong("fee_atoms") ?: 0L,
        transactions = quote?.optInt("transactions", 1)?.coerceAtLeast(1) ?: 1,
        memo = memo,
        spendableAtoms = state.spendableAtoms,
        maxSendableAtoms = state.maxSendableAtoms,
        maxSendableAllAtoms = state.maxSendableAllAtoms,
        maxSendableAllTxs = state.maxSendableAllTxs,
        spendableNotes = state.spendableNotes,
        pending = state.pendingTxid != null,
    )

    fun launchSend() {
        if (amount == null || !form.enough || form.pending) {
            // Vuelve a la revisión, que dice qué falta, en vez de no hacer nada.
            confirming = false
            return
        }
        vm.startSend(to.trim(), amount, memo)
        confirming = false
        step = SendStep.Form
    }

    val result = sending.result
    val failure = sending.error
    when {
        sending.running -> SendWorkingContent(sending.phase, sending.startedAt, sending.step, sending.total)
        result != null -> {
            val txArray = result.optJSONArray("txids")
            val txids = if (txArray != null && txArray.length() > 0) {
                (0 until txArray.length()).map { txArray.getString(it) }
            } else {
                listOf(result.optString("txid")).filter { it.isNotBlank() }
            }
            SendDoneContent(
                amountAtoms = sending.amountAtoms,
                feeAtoms = result.optLong("fee_atoms"),
                provingMs = result.optLong("proving_ms"),
                expiry = result.optInt("expiry"),
                txid = txids.firstOrNull() ?: result.optString("txid"),
                transactions = result.optInt("transactions", txids.size).coerceAtLeast(1),
                txids = txids,
                onDone = {
                    vm.clearSendResult()
                    onDone()
                },
            )
        }
        failure != null -> SendFailedContent(failure, pending = state.pendingTxid != null) {
            vm.clearSendResult()
            step = SendStep.Form
        }
        step == SendStep.Review && confirming -> SendConfirmScreen(
            vm,
            amountAtoms = amount ?: 0,
            onOk = ::launchSend,
            onBack = { confirming = false },
        )
        step == SendStep.Review -> SendReviewContent(form, vm.torMode(), onBack = { step = SendStep.Form }, onSend = { confirming = true })
        else -> SendFormContent(
            form,
            onTo = { to = it.trim() },
            onAmount = { amountText = it },
            onMemo = { memo = it },
            onPaste = { clipboard.getText()?.text?.let { to = parsePaymentText(it).first } },
            onScan = onScan,
            onMax = {
                val maxAtoms = state.maxSendableAllAtoms.takeIf { it > 0 } ?: state.maxSendableAtoms
                amountText = QuanticWallet.atomsToInput(maxAtoms)
            },
            onReview = { step = SendStep.Review },
            onBack = onBack,
        )
    }
}

/**
 * Confirmar el pago: el teclado del PIN siempre a la vista y, si la huella está
 * prendida, el cartel del sistema encima, como en el bloqueo. «Use PIN» o
 * cancelar el cartel dejan el teclado; el botón de la huella lo vuelve a abrir.
 * Antes la huella reemplazaba al PIN y «Use PIN» no llevaba a ningún lado.
 */
@Composable
private fun SendConfirmScreen(vm: WalletViewModel, amountAtoms: Long, onOk: () -> Unit, onBack: () -> Unit) {
    val activity = LocalContext.current as? FragmentActivity
    val biometric = remember { activity != null && vm.biometricEnabled() }
    val ok by rememberUpdatedState(onOk)
    // Una huella que llega cuando esta pantalla ya no está (la app se bloqueó
    // y el cartel quedó abierto) no manda nada.
    val shown = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { shown[0] = false } }
    fun askBiometric() {
        authenticate(
            activity ?: return,
            "Send ${formatZka(amountAtoms)} ${ZokaStark.TICKER}",
            "Confirm it is you",
            onSuccess = { if (shown[0]) ok() },
        )
    }
    LaunchedEffect(Unit) { if (biometric && vm.pinWaitMillis() == 0L) askBiometric() }
    ZkScreen(title = "Confirm", onBack = onBack, scroll = false) {
        PinPrompt(
            title = "Confirm with your PIN",
            check = vm::checkPin,
            waitMillis = vm::pinWaitMillis,
            onOk = { ok() },
            subtitle = "Send ${displayZka(amountAtoms)} ${ZokaStark.TICKER}",
            onBiometric = if (biometric) ({ askBiometric() }) else null,
        )
    }
}

/** El formulario: a quién, cuánto y el memo. */
@Composable
internal fun SendFormContent(
    form: SendFormState,
    onTo: (String) -> Unit,
    onAmount: (String) -> Unit,
    onMemo: (String) -> Unit,
    onPaste: () -> Unit,
    onScan: () -> Unit,
    onMax: () -> Unit,
    onReview: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val c = Zk.colors
    val badAddress = form.to.isNotBlank() && form.kind == null
    val badAmount = form.amountText.isNotBlank() && (form.amountAtoms == null || (form.quoted && !form.enough))
    ZkScreen(
        title = "Send",
        onBack = onBack,
        actions = {
            Column(horizontalAlignment = Alignment.End) {
                ZLabel("Spendable")
                Text(displayZka(form.spendableAtoms), style = Zk.text.mono, color = c.text, maxLines = 1)
            }
        },
        bottom = {
            ZButton(onReview, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large, enabled = form.canReview) {
                ZButtonText("Review")
                ForwardMark()
            }
        },
    ) {
        if (form.pending) {
            Notice(
                "Wait until your last payment is mined (or expires) to send another.",
                title = "A payment is pending",
                tone = ZkTone.Warn,
            )
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZLabel("To")
            ZInput(
                value = form.to,
                onValueChange = onTo,
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Short, full or exchange address",
                isError = badAddress,
                trailing = {
                    Row {
                        FieldIcon(Icons.Outlined.ContentPaste, "Paste", c.textMuted, onPaste)
                        FieldIcon(Icons.Outlined.QrCodeScanner, "Scan", c.accent, onScan)
                    }
                },
            )
            when {
                badAddress -> ErrorText(if (ZokaStark.MAINNET) "Not a Zoka Quantic Mainnet address." else "Not a Zoka Quantic testnet address.")
                form.kind == "short" -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Pill(ZokaStark.SHORT_NAME, tone = ZkTone.Accent)
                    HintText("Resolved by the network when you send.")
                }
                form.kind == "full" -> Pill(ZokaStark.FULL_NAME, tone = ZkTone.Accent)
                form.kind == "integrated" -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Pill("Exchange", tone = ZkTone.Accent)
                    HintText("Customer code ${form.tag.orEmpty()} goes in the encrypted memo.")
                }
            }
            if (!badAddress) form.short?.let { ZokaIdRow(it) }
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZLabel("Amount", Modifier.weight(1f))
                ZChip("MAX", onMax, enabled = form.maxSendableAllAtoms > 0 || form.maxSendableAtoms > 0, role = Role.Button)
            }
            ZInput(
                value = form.amountText,
                onValueChange = onAmount,
                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                placeholder = "0.00",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = badAmount,
                textStyle = Zk.text.monoLarge,
                trailing = { Text(ZokaStark.TICKER, style = Zk.text.mono, color = c.accent, modifier = Modifier.padding(end = 10.dp)) },
            )
            when {
                form.amountText.isNotBlank() && form.amountAtoms == null ->
                    ErrorText(form.amountError ?: "That is not an amount")
                form.quoted && !form.enough -> ErrorText("That amount exceeds what you can send from your available balance.")
                form.quoted && form.transactions > 1 -> HintText(
                    "Splits automatically into ${form.transactions} transactions (up to 8 notes each) · Total fee ${formatZka(form.feeAtoms)} ${ZokaStark.TICKER}",
                )
                form.quoted -> HintText("Fee ${formatZka(form.feeAtoms)} ${ZokaStark.TICKER}")
                form.maxSendableAllTxs > 1 && form.maxSendableAllAtoms > 0 -> HintText(
                    "Full balance (${displayZka(form.maxSendableAllAtoms)} ${ZokaStark.TICKER}) splits automatically in ${form.maxSendableAllTxs} tx" +
                        if (form.spendableNotes > 0) " · ${form.spendableNotes} notes" else "",
                )
            }
        }
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ZLabel("Memo", Modifier.weight(1f))
                Text(
                    "${form.memoBytes} / ${form.memoLimit}",
                    style = Zk.text.mono.copy(fontSize = 11.sp),
                    color = if (form.memoBytes > form.memoLimit) c.danger else c.textMuted,
                )
            }
            ZInput(
                value = form.memo,
                onValueChange = onMemo,
                modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
                placeholder = "Optional. Encrypted with your payment.",
                mono = false,
                singleLine = false,
                isError = form.memoBytes > form.memoLimit,
            )
        }
    }
}

/** Un ícono que se toca dentro de un campo. */
@Composable
private fun FieldIcon(icon: ImageVector, description: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** La flecha de los botones que llevan al paso siguiente. */
@Composable
internal fun ForwardMark() {
    Icon(Icons.Outlined.NorthEast, null, tint = LocalContentColor.current, modifier = Modifier.size(15.dp))
}

/** El resumen antes de autorizar: monto, destino, comisión y total. */
@Composable
internal fun SendReviewContent(form: SendFormState, tor: Boolean, onBack: () -> Unit, onSend: () -> Unit) {
    val amount = form.amountAtoms ?: 0
    ZkScreen(
        title = "Review",
        onBack = onBack,
        bottom = {
            ZButton(onSend, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large, enabled = form.enough && !form.pending) {
                ZButtonText("Send")
                ForwardMark()
            }
        },
    ) {
        Panel(contentPadding = PaddingValues(20.dp), hero = true) {
            Eyebrow("You send", dot = true)
            FittedAmount(displayZka(amount), max = 40.sp, alignment = Alignment.CenterStart)
            ThinDivider()
            Column {
                KeyValueRow("To", middleTruncated(form.to.trim(), 14, 10))
                form.tag?.let { KeyValueRow("Customer code", it) }
                if (form.transactions > 1) {
                    KeyValueRow("Transactions", "${form.transactions} automatic (up to 8 notes each)")
                }
                KeyValueRow(if (form.transactions > 1) "Total fee" else "Network fee", formatZka(form.feeAtoms) + " " + ZokaStark.TICKER)
                KeyValueRow("Total", formatZka(amount + form.feeAtoms) + " " + ZokaStark.TICKER)
                if (form.memo.isNotBlank()) KeyValueRow("Memo", form.memo)
            }
            form.short?.let {
                ThinDivider()
                ZokaIdRow(it, label = "Recipient's Zoka ID")
                HintText("Ask the recipient for their code and compare it before you send.")
            }
        }
        Notice(
            "This phone builds the zero-knowledge proof itself, and that takes a while. Keep ZKAPriv open " +
                "until it is sent." +
                (if (form.transactions > 1) " Each accepted transaction (${form.transactions} total) is saved immediately." else "") +
                (if (tor) " Tor mode is on: sending goes through Tor." else ""),
            title = if (form.transactions > 1) "Multi-transaction proof" else "Proof on this phone",
            tone = ZkTone.Info,
        )
    }
}

/** Mientras el teléfono prueba y manda el pago: las fases reales del motor. */
@Composable
internal fun SendWorkingContent(phase: Int, startedAt: Long, step: Int = 0, total: Int = 0) {
    var elapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsed = ((System.currentTimeMillis() - startedAt) / 1000).coerceAtLeast(0)
            delay(1000)
        }
    }
    val multi = total > 1
    val rawProgress = if (multi && step > 0) {
        val frac = when (phase) {
            3 -> 0.85f
            2 -> 0.4f
            else -> 0.1f
        }
        ((step - 1 + frac) / total.toFloat()).coerceIn(0.03f, 1f)
    } else 0f
    val progress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = androidx.compose.animation.core.tween(350),
        label = "zkaprivMultiSend",
    )
    ZkScreen(title = "Private payment") {
        ProofMatrix(ProofResult.Working)
        SectionTitle(
            if (multi) "Zoka Quantic · Transaction ${step.coerceAtLeast(1)} of $total" else "Zoka Quantic · STARK",
            when (phase) {
                1 -> "Connecting to the network…"
                2 -> if (multi) "Generating proof ${step.coerceAtLeast(1)} of $total…" else "Generating the proof…"
                3 -> if (multi) "Broadcasting ${step.coerceAtLeast(1)} of $total…" else "Broadcasting payment…"
                else -> if (multi) "Preparing $total transactions…" else "Preparing your payment…"
            },
            if (multi) {
                "Each accepted transaction is saved immediately on this phone before starting the next."
            } else {
                "The zero-knowledge proof is generated on your phone. Your payment uses Quantic’s hybrid post-quantum encryption."
            },
        )
        if (multi) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = progress,
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp)),
                color = Zk.colors.accent,
                trackColor = Zk.colors.textMuted.copy(alpha = 0.22f),
            )
        }
        // Cuatro fases que informa el motor; en multi-tx se muestra el paso real.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StepBars(phase.coerceIn(0, 3) + 1, 4)
            Text(
                sendElapsedLabel(multi, progress, elapsed),
                style = Zk.text.mono,
                color = Zk.colors.textMuted,
            )
        }
        HintText("Keep ZKAPriv open while your payment completes.")
    }
}

@Composable
internal fun SendDoneContent(
    amountAtoms: Long,
    feeAtoms: Long,
    provingMs: Long,
    expiry: Int,
    txid: String,
    transactions: Int = 1,
    txids: List<String> = listOf(txid).filter { it.isNotBlank() },
    onDone: () -> Unit,
) {
    ZkScreen(
        title = null,
        bottom = {
            ZButton(onDone, Modifier.fillMaxWidth(), ZButtonVariant.Primary, ZButtonSize.Large) { ZButtonText("Done") }
        },
    ) {
        ProofMatrix(ProofResult.Accepted)
        SectionTitle(
            if (transactions > 1) "$transactions transactions accepted" else "Payment accepted",
            "${displayZka(amountAtoms)} ${ZokaStark.TICKER} on its way",
            if (transactions > 1) {
                "Every step was accepted by the network and is waiting to be included in blocks."
            } else {
                "The network accepted your payment. It is waiting to be included in a block."
            },
        )
        Panel(gap = 0.dp) {
            if (transactions > 1) KeyValueRow("Transactions", "$transactions")
            KeyValueRow(if (transactions > 1) "Total fee" else "Fee", formatZka(feeAtoms) + " " + ZokaStark.TICKER)
            KeyValueRow("Proof took", "%.1f s".format(provingMs / 1000.0))
            KeyValueRow("Valid until block", "%,d".format(expiry))
            if (txids.size > 1) {
                txids.take(8).forEachIndexed { i, id ->
                    CopyableKeyValueRow("Transaction ${i + 1}", id)
                }
                if (txids.size > 8) {
                    HintText("…and ${txids.size - 8} more transactions in Activity.")
                }
            } else {
                CopyableKeyValueRow("Transaction id", txid)
            }
        }
    }
}

@Composable
internal fun SendFailedContent(message: String, pending: Boolean, onBack: () -> Unit) {
    ZkScreen(
        title = null,
        bottom = {
            ZButton(onBack, Modifier.fillMaxWidth(), ZButtonVariant.Secondary, ZButtonSize.Large) { ZButtonText("Back") }
        },
    ) {
        ProofMatrix(ProofResult.Failed)
        SectionTitle("Check your payment", if (pending) "Awaiting confirmation" else "Could not send", null)
        Notice(message, tone = ZkTone.Err)
        if (pending) {
            HintText("The payment may have reached the network. Funds stay reserved until confirmation or expiry. Do not repeat it yet.")
        }
    }
}

/**
 * The time line under the send steps: «m:ss», and in a multi-transaction send
 * «NN% · m:ss». The percent is put in by hand: inside a format string «45% ·»
 * reads as a conversion and threw UnknownFormatConversionException, which
 * closed the app at the first frame of every multi-transaction send (4.2.6).
 */
internal fun sendElapsedLabel(multi: Boolean, progress: Float, elapsedSeconds: Long): String {
    val seconds = elapsedSeconds.coerceAtLeast(0)
    val clock = "%d:%02d".format(seconds / 60, seconds % 60)
    if (!multi) return clock
    val percent = (progress.coerceIn(0f, 1f) * 100).toInt()
    return "$percent% · $clock"
}
