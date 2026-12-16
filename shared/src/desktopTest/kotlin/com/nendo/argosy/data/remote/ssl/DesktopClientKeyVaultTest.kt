package com.nendo.argosy.data.remote.ssl

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class DesktopClientKeyVaultTest {
    private val dir = createTempDirectory("client-vault").toFile()
    private val file = File(dir, "vault.p12")

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun anIdentitySurvivesARestartInAFileOnlyTheUserCanRead() {
        val identity = identity()
        DesktopClientKeyVault(file).put("romm", identity)

        val read = assertNotNull(DesktopClientKeyVault(file).get("romm"))
        assertContentEquals(identity.privateKey.encoded, read.privateKey.encoded)
        assertEquals(identity.chain.toList(), read.chain.toList())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
    }

    @Test
    fun aDeletedIdentityIsGone() {
        DesktopClientKeyVault(file).put("romm", identity())
        DesktopClientKeyVault(file).delete("romm")
        assertNull(DesktopClientKeyVault(file).get("romm"))
    }

    private fun identity(): ClientIdentity {
        val made = File(dir, "made.p12")
        if (!made.exists()) {
            val keytool = File(System.getProperty("java.home"), "bin/keytool").path
            val process = ProcessBuilder(
                keytool, "-genkeypair", "-alias", "test", "-keyalg", "EC", "-dname", "CN=test", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", made.path, "-storepass", "changeit"
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor(), output)
        }
        val store = KeyStore.getInstance("PKCS12").apply { made.inputStream().use { load(it, "changeit".toCharArray()) } }
        return ClientIdentity(
            store.getKey("test", "changeit".toCharArray()) as PrivateKey,
            arrayOf(store.getCertificate("test") as X509Certificate)
        )
    }
}
