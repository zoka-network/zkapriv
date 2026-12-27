package com.zoka.zkapriv.ui.quantic

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.zoka.zkapriv.ui.qrscanner.QrScannerScreen
import com.zoka.zkapriv.ui.theme.ZK_DURATION_ENTER
import com.zoka.zkapriv.ui.theme.ZK_DURATION_FAST
import com.zoka.zkapriv.ui.theme.Zk
import com.zoka.zkapriv.ui.theme.ZkEasing

/**
 * ZKAPriv: toda la app sobre Zoka Quantic Testnet v3.
 *
 * `locked` lo maneja la actividad (se bloquea al salir y a los 5 minutos sin
 * uso); `onUnlocked` le avisa que el PIN o la huella fueron correctos.
 */
@Composable
fun QuanticApp(vm: WalletViewModel, locked: Boolean, onUnlocked: () -> Unit,
    payment: String? = null, onPaymentHandled: () -> Unit = {}) {
    val nav = rememberNavController()
    val animate = Zk.animations
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route.orEmpty()
    val tabs = route in walletRoutes && !locked

    // Wallet siempre es la base de la pila: volver a ella es sacar lo de
    // arriba. La pantalla actual se lee del controlador en cada toque: la
    // referencia a esta función que recibe la barra puede quedar memorizada con
    // la ruta de cuando se dibujó, y con esa ruta vieja ("home") tocar Wallet
    // desde Send o Receive no hacía nada (3/11/2026). Tampoco se usa
    // restoreState: devolvía la pila guardada de otra pestaña.
    // Receive y Network se abren en una hoja sobre la pantalla actual.
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    fun selectTab(destination: String) {
        if (destination == "receive" || destination == "network") {
            sheet = destination
            return
        }
        sheet = null
        if (nav.currentBackStackEntry?.destination?.route == destination) return
        if (destination == "home") {
            if (!nav.popBackStack("home", inclusive = false)) {
                nav.navigate("home") { popUpTo(0); launchSingleTop = true }
            }
            return
        }
        nav.navigate(destination) {
            popUpTo("home")
            launchSingleTop = true
        }
    }
    val start = remember {
        when {
            !vm.hasWallet() -> "welcome"
            locked -> "lock"
            else -> "home"
        }
    }

    // Al bloquearse, a la pantalla de bloqueo; la cadena se deja de leer.
    // Un pago a medio armar, confirmando o en camino no se pierde: Send queda
    // debajo del bloqueo y al abrir se vuelve a él con lo escrito (16/12/2026:
    // el bloqueo de los 5 minutos borraba el envío que esperaba la huella).
    // Desde cualquier otra pantalla, como siempre: al abrir, Wallet.
    LaunchedEffect(locked) {
        if (locked) {
            vm.stopSync()
            val current = nav.currentDestination?.route
            if (vm.hasWallet() && current != "lock") {
                cancelOpenBiometricPrompt()
                if (current == "send") {
                    nav.navigate("lock") { launchSingleTop = true }
                } else {
                    nav.navigate("lock") { popUpTo(0) }
                }
            }
        } else if (vm.hasWallet()) {
            vm.startSync()
        }
    }

    // El enlace solo completa el formulario, después de desbloquear. Nunca envía.
    LaunchedEffect(payment, locked, route) {
        if (payment != null && !locked && vm.hasWallet() && route in walletRoutes) {
            selectTab("send")
            nav.currentBackStackEntry?.savedStateHandle?.set("qr", payment)
            onPaymentHandled()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalWalletTabs provides tabs) {
            NavHost(
                modifier = Modifier.weight(1f),
                navController = nav,
                startDestination = start,
                enterTransition = {
                    if (animate) slideInHorizontally(tween(ZK_DURATION_ENTER, easing = ZkEasing)) { it / 6 } +
                        fadeIn(tween(ZK_DURATION_ENTER)) else EnterTransition.None
                },
                exitTransition = { if (animate) fadeOut(tween(ZK_DURATION_FAST)) else ExitTransition.None },
                popEnterTransition = { if (animate) fadeIn(tween(ZK_DURATION_ENTER)) else EnterTransition.None },
                popExitTransition = {
                    if (animate) slideOutHorizontally(tween(ZK_DURATION_FAST)) { it / 6 } +
                        fadeOut(tween(ZK_DURATION_FAST)) else ExitTransition.None
                },
            ) {
                // ── Onboarding ───────────────────────────────────────────────────────
                composable("welcome") {
                    WelcomeScreen(
                        onCreate = {
                            vm.startNewWallet()
                            nav.navigate("backup")
                        },
                        onRestore = { nav.navigate("restore") },
                    )
                }
                composable("backup") {
                    val words = remember { vm.draftPhrase?.split(" ").orEmpty() }
                    BackupPhraseScreen(words, onBack = { nav.popBackStack() }, onContinue = { nav.navigate("verify") })
                }
                composable("verify") {
                    val words = remember { vm.draftPhrase?.split(" ").orEmpty() }
                    VerifyPhraseScreen(words, onBack = { nav.popBackStack() }, onVerified = {
                        vm.commitPhrase()
                        nav.navigate("pin") { popUpTo("welcome") }
                    })
                }
                composable("restore") {
                    RestoreScreen(vm::validPhrase, onBack = { nav.popBackStack() }, onRestored = { phrase, addressesUsed ->
                        vm.useRestoredPhrase(phrase, addressesUsed)
                        vm.commitPhrase()
                        nav.navigate("pin") { popUpTo("welcome") }
                    })
                }
                composable("pin") {
                    PinSetupScreen(steps = 3, onBack = { nav.popBackStack() }, onPinSet = { pin ->
                        vm.setPin(pin)
                        nav.navigate("biometric")
                    })
                }
                composable("biometric") {
                    BiometricOfferScreen(onDone = { enabled ->
                        vm.finishOnboarding(enabled)
                        onUnlocked()
                        vm.startSync()
                        nav.navigate("home") { popUpTo(0) }
                    })
                }

                // ── Bloqueo ──────────────────────────────────────────────────────────
                composable("lock") {
                    // Atrás nunca saca el bloqueo: con Send debajo, volver lo
                    // mostraría sin PIN. La app se va al fondo, como al salir.
                    val activity = LocalContext.current as? Activity
                    BackHandler { activity?.moveTaskToBack(true) }
                    LockScreen(
                        vm,
                        onUnlocked = {
                            onUnlocked()
                            if (nav.previousBackStackEntry?.destination?.route == "send") {
                                nav.popBackStack()
                            } else {
                                nav.navigate("home") { popUpTo(0) }
                            }
                        },
                        onForgot = { nav.navigate("reset") { launchSingleTop = true } },
                    )
                }
                composable("reset") {
                    ResetScreen(vm, onBack = { nav.popBackStack() }, onWiped = {
                        nav.navigate("welcome") { popUpTo(0) }
                    })
                }

                // ── Billetera ────────────────────────────────────────────────────────
                composable("home") {
                    HomeScreen(
                        vm,
                        onWallets = { nav.navigate("wallets") { launchSingleTop = true } },
                        onSettings = { selectTab("settings") },
                        onSendProgress = { selectTab("send") },
                    )
                }
                composable("network") { NetworkScreen(vm, onBack = { nav.popBackStack() }) }

                // ── Varias billeteras: lista y alta desde adentro ───────────────────
                composable("wallets") {
                    WalletsScreen(
                        vm,
                        onBack = { nav.popBackStack() },
                        onCreate = {
                            vm.startNewWallet()
                            nav.navigate("wallets/backup")
                        },
                        onRestore = { nav.navigate("wallets/restore") },
                    )
                }
                composable("wallets/backup") {
                    val words = remember { vm.draftPhrase?.split(" ").orEmpty() }
                    BackupPhraseScreen(
                        words,
                        onBack = {
                            vm.clearDraft()
                            nav.popBackStack()
                        },
                        onContinue = { nav.navigate("wallets/verify") },
                    )
                }
                composable("wallets/verify") {
                    val words = remember { vm.draftPhrase?.split(" ").orEmpty() }
                    VerifyPhraseScreen(words, onBack = { nav.popBackStack() }, onVerified = { nav.navigate("wallets/name") })
                }
                composable("wallets/restore") {
                    RestoreScreen(vm::validPhrase, onBack = { nav.popBackStack() }, onRestored = { phrase, addressesUsed ->
                        vm.useRestoredPhrase(phrase, addressesUsed)
                        nav.navigate("wallets/name")
                    })
                }
                composable("wallets/name") {
                    WalletNameScreen(vm, onBack = { nav.popBackStack() }, onAdded = {
                        nav.popBackStack("home", inclusive = false)
                    })
                }
                composable("send") { entry ->
                    var scanned by remember { mutableStateOf<String?>(null) }
                    val handle = entry.savedStateHandle
                    LaunchedEffect(handle) {
                        handle.getStateFlow<String?>("qr", null).collect { value ->
                            if (value != null) {
                                scanned = value
                                handle["qr"] = null
                            }
                        }
                    }
                    SendScreen(
                        vm,
                        scanned = scanned,
                        onScan = { nav.navigate("scan") },
                        onDone = { selectTab("home") },
                        onScannedHandled = { scanned = null },
                    )
                }
                composable("scan") {
                    QrScannerScreen(
                        onNavigateBack = { nav.popBackStack() },
                        onQrCodeScanned = { text ->
                            // Escaneado desde Send vuelve con el resultado; desde
                            // el inicio, abre la pestaña Send con lo leído.
                            val previous = nav.previousBackStackEntry
                            if (previous?.destination?.route == "send") {
                                previous.savedStateHandle["qr"] = text
                                nav.popBackStack()
                            } else {
                                nav.popBackStack()
                                selectTab("send")
                                nav.currentBackStackEntry?.savedStateHandle?.set("qr", text)
                            }
                        },
                    )
                }
                composable("receive") { ReceiveScreen(vm) }
                composable("history") {
                    HistoryScreen(vm, onMovement = { nav.navigate("movement/$it") })
                }
                composable("movement/{txid}") { entry ->
                    MovementScreen(vm, entry.arguments?.getString("txid").orEmpty(), onBack = { nav.popBackStack() })
                }
                composable("settings") {
                    SettingsScreen(
                        vm,
                        onBack = null,
                        onWallets = { nav.navigate("wallets") { launchSingleTop = true } },
                        onNetwork = { nav.navigate("network") { launchSingleTop = true } },
                        onReveal = { nav.navigate("reveal/$it") },
                        onChangePin = { nav.navigate("changepin") },
                        onReset = { nav.navigate("reset") { launchSingleTop = true } },
                    )
                }
                composable("reveal/{what}") { entry ->
                    RevealScreen(vm, entry.arguments?.getString("what").orEmpty(), onBack = { nav.popBackStack() })
                }
                composable("changepin") {
                    ChangePinScreen(vm, onBack = { nav.popBackStack() }, onDone = { nav.popBackStack() })
                }
            }
        }
        if (tabs) WalletNavigation(route, ::selectTab)
    }
    // Al bloquearse o salir de la billetera, la hoja se cierra.
    if (!tabs && sheet != null) LaunchedEffect(Unit) { sheet = null }
    when (sheet.takeIf { tabs }) {
        "receive" -> WindowSheet("Receive", onDismiss = { sheet = null }, half = 0.74f) { ReceivePanel(vm) }
        "network" -> WindowSheet("Network", onDismiss = { sheet = null }) {
            val state by vm.state.collectAsState()
            val wallets by vm.wallets.collectAsState()
            val active by vm.activeWallet.collectAsState()
            NetworkPanel(state, wallets.firstOrNull { it.id == active }?.publicAccountId.orEmpty()) {
                sheet = null
                nav.navigate("network") { launchSingleTop = true }
            }
        }
    }
    }
}
