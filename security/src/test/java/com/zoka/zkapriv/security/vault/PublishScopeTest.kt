package com.zoka.zkapriv.security.vault

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

/**
 * Las marcas de publicación de la prueba cerrada de Play no pisan las de la
 * mainnet: sin meta-dato, las claves son las de siempre.
 */
class PublishScopeTest {
    @Test fun withoutScopeTheKeyIsTheUsualOne() {
        assertEquals("address_published", QuanticVault.publishedKeyBase(null))
        assertEquals("address_published", QuanticVault.publishedKeyBase(""))
        assertEquals("address_published", QuanticVault.publishedKeyBase("  "))
    }

    @Test fun theClosedTestKeepsItsMarksApart() {
        assertEquals("address_published~testnet-preview", QuanticVault.publishedKeyBase("testnet-preview"))
    }

    @Test fun aVaultWithoutManifestDataWritesTheUsualKeys() {
        val prefs = mock(SharedPreferences::class.java)
        val editor = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        org.mockito.Mockito.`when`(prefs.edit()).thenReturn(editor)
        val vault = QuanticVault(mock(Context::class.java)).also {
            val field = QuanticVault::class.java.getDeclaredField("prefs\$delegate")
            field.isAccessible = true
            field.set(it, lazy { prefs })
        }
        vault.setPublished("main", true)
        vault.setPublished("other", 2, true)
        vault.setPublishedAt("other", 2, 7L)
        verify(editor).putBoolean("address_published", true)
        verify(editor).putBoolean("address_published.other#2", true)
        verify(editor).putLong("address_published.other#2@at", 7L)
    }
}
