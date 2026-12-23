package com.zoka.zkapriv.network.quantic

import com.zoka.zkapriv.network.nativebridge.ZokaStark
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ViewKeyScopeTest {
    @Test fun anIncomingRequestNeverAcceptsTheFullKeyReturnedByAnOldEngine() {
        assertThrows(IllegalStateException::class.java) {
            ViewKeyScope.INCOMING.validateExport("", "zqtestview2fixture")
        }
        assertThrows(IllegalStateException::class.java) {
            ViewKeyScope.INCOMING.validateExport("full", "zqtestview2fixture")
        }
        assertThrows(IllegalStateException::class.java) {
            ViewKeyScope.INCOMING.validateExport("incoming", "zqtestview2fixture")
        }
    }

    @Test fun eachScopeRequiresItsOwnKindAndNetworkPrefix() {
        // The build's network (testnet, or mainnet with -Pzkapriv.network=mainnet) and the other one.
        val incoming = ViewKeyScope.INCOMING.prefixOn(ZokaStark.NETWORK)
        val full = ViewKeyScope.FULL.prefixOn(ZokaStark.NETWORK)
        val otherIncoming = ViewKeyScope.INCOMING.prefixOn(if (ZokaStark.MAINNET) "testnet" else "mainnet")
        assertEquals("${incoming}fixture", ViewKeyScope.INCOMING.validateExport("incoming", "${incoming}fixture"))
        assertEquals("${full}fixture", ViewKeyScope.FULL.validateExport("full", "${full}fixture"))
        for (invalid in listOf("${otherIncoming}fixture", incoming, "")) {
            assertThrows(IllegalStateException::class.java) {
                ViewKeyScope.INCOMING.validateExport("incoming", invalid)
            }
        }
        assertThrows(IllegalStateException::class.java) {
            ViewKeyScope.FULL.validateExport("incoming", "${incoming}fixture")
        }
    }

    @Test fun eachNetworkHasItsOwnViewKeyPrefixes() {
        assertEquals("zqtestviewin2", ViewKeyScope.INCOMING.prefixOn("testnet"))
        assertEquals("zqtestview2", ViewKeyScope.FULL.prefixOn("testnet"))
        assertEquals("zqviewin2", ViewKeyScope.INCOMING.prefixOn("mainnet"))
        assertEquals("zqview2", ViewKeyScope.FULL.prefixOn("mainnet"))
    }

    @Test fun aWalletChangedWhileWaitingIsNeverExported() = runBlocking {
        var called = false
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                exportViewKeyForWallet("first", { "second" }, ViewKeyScope.INCOMING) {
                    called = true
                    "must not be returned"
                }
            }
        }
        assertFalse(called)
    }

    @Test fun aLateResultForAnotherWalletIsDiscarded() {
        var active = "first"
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                exportViewKeyForWallet("first", { active }, ViewKeyScope.INCOMING) {
                    active = "second"
                    "late result"
                }
            }
        }
    }

    @Test fun cancellationDuringNativeDerivationDiscardsTheKey() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                val job = coroutineContext[Job]!!
                exportViewKeyForWallet("first", { "first" }, ViewKeyScope.INCOMING) {
                    job.cancel()
                    "late result"
                }
            }
        }
    }

    @Test fun aSuccessfulExportKeepsTheSelectedScopeAndWallet() = runBlocking {
        val result = exportViewKeyForWallet("first", { "first" }, ViewKeyScope.INCOMING) {
            assertEquals(ViewKeyScope.INCOMING, it)
            "incoming result"
        }
        assertEquals("incoming result", result)
    }
}
