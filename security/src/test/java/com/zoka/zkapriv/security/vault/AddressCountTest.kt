package com.zoka.zkapriv.security.vault

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class AddressCountTest {
    private fun vaultWith(prefs: SharedPreferences): QuanticVault =
        QuanticVault(mock(Context::class.java)).also {
            val field = QuanticVault::class.java.getDeclaredField("prefs\$delegate")
            field.isAccessible = true
            field.set(it, lazy { prefs })
        }

    @Test fun storePhraseClampsAndPersistsAddressCount() {
        val prefs = mock(SharedPreferences::class.java)
        val editor = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        `when`(prefs.edit()).thenReturn(editor)
        val vault = vaultWith(prefs)

        vault.storePhrase("abandon art", birth = 1, addressCount = 4)
        verify(editor).putInt("address_count", 4)

        vault.storePhrase("abandon art", birth = 1, addressCount = 99)
        verify(editor).putInt("address_count", QuanticVault.MAX_ADDRESSES)

        vault.storePhrase("abandon art", birth = 1, addressCount = 0)
        verify(editor).putInt("address_count", 1)
    }

    @Test fun addressCountDefaultsToOneAndUpdatesByWalletId() {
        val prefs = mock(SharedPreferences::class.java)
        val editor = mock(SharedPreferences.Editor::class.java, RETURNS_SELF)
        `when`(prefs.edit()).thenReturn(editor)
        `when`(prefs.getString("wallets", null)).thenReturn("main,extra")
        `when`(prefs.getInt(anyString(), anyInt())).thenAnswer { it.arguments[1] }
        `when`(prefs.getInt("address_count.extra", 1)).thenReturn(5)
        val vault = vaultWith(prefs)

        assertEquals(1, vault.addressCount("main"))
        assertEquals(5, vault.addressCount("extra"))

        vault.setAddressCount("extra", 6)
        verify(editor).putInt("address_count.extra", 6)

        vault.setBirth("extra", 0)
        verify(editor).putInt("birth.extra", 1)
    }
}
