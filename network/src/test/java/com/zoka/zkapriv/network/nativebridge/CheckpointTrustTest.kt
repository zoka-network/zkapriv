package com.zoka.zkapriv.network.nativebridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class CheckpointTrustTest {
    @get:Rule val folder = TemporaryFolder()

    private val genesis = "ab".repeat(32)
    private val authority = """{"schema":"zoka-quantic-checkpoint-authority-v1","chain_id":"zoka-quantic-mainnet"}"""
        .toByteArray()
    private val authoritySha = MessageDigest.getInstance("SHA-256").digest(authority)
        .joinToString("") { "%02x".format(it) }

    private fun install(dir: File, genesis: String, sha: String, packaged: ByteArray?): Map<String, String> {
        val env = linkedMapOf<String, String>()
        CheckpointTrust.install(dir, genesis, sha, { packaged?.inputStream() }) { name, value -> env[name] = value }
        return env
    }

    @Test fun theTestnetBuildSetsNothing() {
        val dir = folder.newFolder()
        assertEquals(emptyMap<String, String>(), install(dir, "", "", null))
    }

    @Test fun aBuildWithoutRehearsalKeysRemovesAnOlderRehearsalFile() {
        val dir = folder.newFolder()
        File(dir, CheckpointTrust.AUTHORITY_FILE_NAME).writeText("old rehearsal")
        assertEquals(mapOf(CheckpointTrust.GENESIS_ENV to genesis), install(dir, genesis, "", null))
        assertFalse(File(dir, CheckpointTrust.AUTHORITY_FILE_NAME).exists())
    }

    @Test fun aRehearsalBuildGivesTheEngineItsBlockOneAndItsKeys() {
        val dir = File(folder.root, "not-yet")
        val env = install(dir, genesis, authoritySha, authority)
        val file = File(dir, CheckpointTrust.AUTHORITY_FILE_NAME)
        assertEquals(
            mapOf(CheckpointTrust.GENESIS_ENV to genesis, CheckpointTrust.AUTHORITY_FILE_ENV to file.absolutePath),
            env,
        )
        assertArrayEquals(authority, file.readBytes())
        assertFalse(File(dir, "${CheckpointTrust.AUTHORITY_FILE_NAME}.tmp").exists())
    }

    @Test fun aPackagedFileThatIsNotTheBuildsOneIsNotWritten() {
        assertRefused(packaged = "{}".toByteArray())
    }

    @Test fun aMissingPackagedFileIsNotWritten() {
        assertRefused(packaged = null)
    }

    private fun assertRefused(packaged: ByteArray?) {
        val dir = folder.newFolder()
        val file = File(dir, CheckpointTrust.AUTHORITY_FILE_NAME)
        file.writeText("old rehearsal")
        val env = linkedMapOf<String, String>()
        try {
            CheckpointTrust.install(dir, genesis, authoritySha, { packaged?.inputStream() }) { name, value ->
                env[name] = value
            }
            fail("expected an IOException")
        } catch (expected: IOException) {
            // The engine still gets the variable and then says it cannot read the file.
        }
        assertEquals(file.absolutePath, env[CheckpointTrust.AUTHORITY_FILE_ENV])
        assertFalse(file.exists())
    }
}
