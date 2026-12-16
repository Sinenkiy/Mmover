package com.divinegames.mmover

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** These tests exercise the real device Keystore, including Android 5's RSA wrapping path. */
@RunWith(AndroidJUnit4::class)
class SecurePurchaseJournalTest {
    private lateinit var context: Context
    private lateinit var sandbox: File

    @Before
    fun setUp() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = UUID.randomUUID().toString().replace("-", "")
        sandbox = File(target.noBackupFilesDir, "purchase-journal-test-$suffix")
        assertTrue(sandbox.mkdirs())
        context = object : ContextWrapper(target) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = sandbox
            override fun getPackageName(): String = "${target.packageName}.journaltest.$suffix"
        }
    }

    @After
    fun tearDown() {
        if (::context.isInitialized) deleteKeys()
        if (::sandbox.isInitialized) sandbox.deleteRecursively()
    }

    @Test
    fun missingJournalHasNoSessionOrGrantAndDoesNotInventInstallationId() {
        assertEquals(PurchaseJournal("test"), SecurePurchaseJournal(context, "test").read())
        assertFalse(journalFile("test").exists())
    }

    @Test
    fun encryptedRoundTripAcrossInstancesPreservesSessionOrderAndLease() {
        val value = fixture("test")
        assertTrue(SecurePurchaseJournal(context, "test").write(value))
        assertEquals(value, SecurePurchaseJournal(context, "test").read())

        val file = journalFile("test")
        assertTrue(file.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
        val storedText = file.readBytes().toString(Charsets.ISO_8859_1)
        listOf(
            value.installationId,
            value.session!!.accessToken,
            value.session.email,
            value.pendingInvoiceId!!,
            value.idempotencyKey!!,
            "offlineValidUntilSeconds"
        ).forEach { assertFalse("Private journal data was persisted in plaintext", storedText.contains(it)) }
    }

    @Test
    fun repeatedWritesUseFreshEncryptionAndClearSignedOutFieldsDurably() {
        val store = SecurePurchaseJournal(context, "test")
        val value = fixture("test")
        assertTrue(store.write(value))
        val first = journalFile("test").readBytes()
        assertTrue(store.write(value))
        assertFalse(first.contentEquals(journalFile("test").readBytes()))
        assertEquals(value, SecurePurchaseJournal(context, "test").read())

        val signedOut = PurchaseJournal("test", installationId = value.installationId)
        assertTrue(store.write(signedOut))
        assertEquals(signedOut, SecurePurchaseJournal(context, "test").read())
    }

    @Test
    fun environmentsAreIsolatedAndCopiedCiphertextCannotGrantAccess() {
        val test = fixture("test")
        val production = fixture("production")
        assertTrue(SecurePurchaseJournal(context, "test").write(test))
        assertTrue(SecurePurchaseJournal(context, "production").write(production))
        assertEquals(test, SecurePurchaseJournal(context, "test").read())
        assertEquals(production, SecurePurchaseJournal(context, "production").read())

        journalFile("production").writeBytes(journalFile("test").readBytes())
        assertEquals(PurchaseJournal("production"), SecurePurchaseJournal(context, "production").read())
        assertEquals(test, SecurePurchaseJournal(context, "test").read())
    }

    @Test
    fun corruptCiphertextFailsClosedAndAllowsFreshLoginState() {
        val store = SecurePurchaseJournal(context, "test")
        assertTrue(store.write(fixture("test")))
        val corrupted = journalFile("test").readBytes()
        corrupted[corrupted.lastIndex] = (corrupted.last().toInt() xor 1).toByte()
        journalFile("test").writeBytes(corrupted)
        assertEquals(PurchaseJournal("test"), SecurePurchaseJournal(context, "test").read())

        val fresh = PurchaseJournal("test", installationId = "fresh-installation-after-corruption")
        assertTrue(store.write(fresh))
        assertEquals(fresh, SecurePurchaseJournal(context, "test").read())
    }

    @Test
    fun lostKeystoreKeyFailsClosedAndCanPersistNewSignedOutInstallation() {
        val store = SecurePurchaseJournal(context, "test")
        assertTrue(store.write(fixture("test")))
        deleteKeys()
        assertEquals(PurchaseJournal("test"), SecurePurchaseJournal(context, "test").read())

        val fresh = PurchaseJournal("test", installationId = "fresh-installation-after-key-loss")
        assertTrue(store.write(fresh))
        assertEquals(fresh, SecurePurchaseJournal(context, "test").read())
    }

    @Test
    fun wrongEnvironmentWriteCannotOverwriteExistingGrant() {
        val store = SecurePurchaseJournal(context, "test")
        val value = fixture("test")
        assertTrue(store.write(value))
        assertFalse(store.write(fixture("production")))
        assertFalse(store.write(value.copy(access = value.access!!.copy(environment = "production"))))
        assertEquals(value, SecurePurchaseJournal(context, "test").read())
    }

    @Test
    fun failedRevocationWriteInvalidatesPreviouslyPersistedGrantAcrossInstances() {
        val oldGrant = fixture("test")
        val production = fixture("production")
        assertTrue(SecurePurchaseJournal(context, "test").write(oldGrant))
        assertTrue(SecurePurchaseJournal(context, "production").write(production))
        assertEquals(oldGrant, SecurePurchaseJournal(context, "test").read())

        val blockingFile = File(sandbox, "not-a-directory").apply { writeText("test fixture") }
        val blockedContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = blockingFile
        }
        val store = SecurePurchaseJournal(blockedContext, "test")
        assertFalse(store.write(oldGrant.copy(access = null)))
        // The original file is still present, but its key must no longer authorize it.
        assertTrue(journalFile("test").isFile)
        assertEquals(PurchaseJournal("test"), SecurePurchaseJournal(context, "test").read())
        assertEquals(production, SecurePurchaseJournal(context, "production").read())

        val signedOut = PurchaseJournal("test", oldGrant.installationId)
        assertTrue(SecurePurchaseJournal(context, "test").write(signedOut))
        assertEquals(signedOut, SecurePurchaseJournal(context, "test").read())
    }

    private fun fixture(environment: String) = PurchaseJournal(
        environment = environment,
        installationId = "installation-4a14b4ae-4456-49e9-8747-79bfe3ef7db3",
        session = PurchaseSession(
            accessToken = "fake-instrumentation-token-c1b2c3d4-private",
            email = "journal-instrumentation@example.invalid",
            expiresAtWallMs = 1_800_000_123_456L,
            absoluteExpiresAtWallMs = 1_801_000_123_456L,
            userId = "fake-user-67dcd642"
        ),
        access = PaidAccess(
            environment = environment,
            productId = "no_ads_forever",
            userId = "fake-user-67dcd642",
            deviceId = "installation-4a14b4ae-4456-49e9-8747-79bfe3ef7db3",
            checkedAtSeconds = 1_800_000_000L,
            offlineValidUntilSeconds = 1_800_604_800L,
            receivedWallTimeMs = 1_800_000_000_123L,
            receivedElapsedTimeMs = 1_234_567L
        ),
        idempotencyKey = "idempotency-198e7bb8-285b-42ca-9238-c4fd885e08cf",
        pendingInvoiceId = "1234567890123456"
    )

    private fun journalFile(environment: String) = File(context.noBackupFilesDir, "mmover-purchases/$environment.journal")

    private fun deleteKeys() {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val aliases = mutableListOf<String>()
        val entries = store.aliases()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement()
            if (name.startsWith("${context.packageName}.mmover.backend-journal.")) aliases.add(name)
        }
        aliases.forEach(store::deleteEntry)
    }
}
