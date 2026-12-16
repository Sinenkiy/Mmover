package com.divinegames.mmover

import android.content.Context
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

/** Encrypted, device-bound state. A missing or unreadable journal grants no access. */
internal class SecurePurchaseJournal(context: Context, private val environment: String) : PurchaseJournalStore {
    private val context = context.applicationContext
    private val aliasPrefix = "${this.context.packageName}.mmover.backend-journal.$environment"
    private val file: File
        get() = File(context.noBackupFilesDir, "mmover-purchases/$environment.journal")

    init {
        require(environment == "test" || environment == "production")
    }

    override fun read(): PurchaseJournal = synchronized(storageLock) {
        try {
            val encrypted = readBytes(AtomicFile(file))
            val plaintext = decrypt(encrypted)
            try {
                deserialize(plaintext)
            } finally {
                plaintext.fill(0)
            }
        } catch (_: Exception) {
            PurchaseJournal(environment)
        }
    }

    override fun write(value: PurchaseJournal): Boolean = synchronized(storageLock) {
        if (value.environment != environment || value.access?.let { it.environment != environment } == true) {
            return@synchronized false
        }
        val success = try {
            val plaintext = serialize(value)
            val encrypted = try {
                require(plaintext.size <= MAX_PLAINTEXT_BYTES)
                encryptWithRecovery(plaintext, value.session == null && value.access == null)
            } finally {
                plaintext.fill(0)
            }
            val destination = file
            val parent = requireNotNull(destination.parentFile)
            check(parent.isDirectory || parent.mkdirs())
            val atomic = AtomicFile(destination)
            var stream: FileOutputStream? = null
            try {
                stream = atomic.startWrite()
                stream.write(encrypted)
                stream.flush()
                stream.fd.sync()
                atomic.finishWrite(stream)
                stream = null
                // AtomicFile's commit API has no success result. Verify the committed bytes.
                readBytes(atomic).contentEquals(encrypted)
            } catch (_: Exception) {
                if (stream != null) atomic.failWrite(stream)
                false
            }
        } catch (_: Exception) {
            false
        }
        if (!success) invalidateUnreadableJournal()
        success
    }

    private fun invalidateUnreadableJournal() {
        // A failed logout/revocation write must not revive the preceding grant after restart.
        // Delete both generations: an OS upgrade can leave an older RSA-encrypted file.
        val store = runCatching { keyStore() }.getOrNull()
        if (store != null) {
            for (mode in intArrayOf(MODE_AES, MODE_RSA)) {
                runCatching { store.deleteEntry(alias(mode)) }
            }
        }
        runCatching { AtomicFile(file).delete() }
    }

    private fun encryptWithRecovery(plaintext: ByteArray, mayReplaceKey: Boolean): ByteArray {
        return try {
            encryptAndVerify(plaintext)
        } catch (failure: GeneralSecurityException) {
            if (!mayReplaceKey) throw failure
            replaceCurrentKey()
            encryptAndVerify(plaintext)
        } catch (failure: ProviderException) {
            if (!mayReplaceKey) throw failure
            replaceCurrentKey()
            encryptAndVerify(plaintext)
        }
    }

    private fun replaceCurrentKey() {
        // Recovery can only persist a signed-out state, never recover an old access grant.
        keyStore().deleteEntry(alias(if (Build.VERSION.SDK_INT >= 23) MODE_AES else MODE_RSA))
    }

    private fun encryptAndVerify(plaintext: ByteArray): ByteArray {
        val mode = if (Build.VERSION.SDK_INT >= 23) MODE_AES else MODE_RSA
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        var wrapped = byteArrayOf()
        if (Build.VERSION.SDK_INT >= 23) {
            cipher.init(Cipher.ENCRYPT_MODE, ModernKeys.getOrCreate(alias(MODE_AES)))
        } else {
            val rawKey = ByteArray(32).also(random::nextBytes)
            try {
                val publicKey = LegacyKeys.getOrCreate(context, alias(MODE_RSA))
                wrapped = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                    init(Cipher.ENCRYPT_MODE, publicKey)
                    doFinal(rawKey)
                }
                val iv = ByteArray(IV_BYTES).also(random::nextBytes)
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(TAG_BITS, iv))
            } finally {
                rawKey.fill(0)
            }
        }
        cipher.updateAAD(aad(mode))
        val ciphertext = cipher.doFinal(plaintext)
        val iv = cipher.iv
        require(iv.size == IV_BYTES)
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use {
            it.writeInt(MAGIC)
            it.writeByte(VERSION)
            it.writeByte(mode)
            it.writeInt(wrapped.size)
            it.write(wrapped)
            it.write(iv)
            it.writeInt(ciphertext.size)
            it.write(ciphertext)
        }
        return output.toByteArray().also { encrypted ->
            val check = decrypt(encrypted)
            try {
                if (!check.contentEquals(plaintext)) throw GeneralSecurityException()
            } finally {
                check.fill(0)
            }
        }
    }

    private fun decrypt(encrypted: ByteArray): ByteArray {
        require(encrypted.size <= MAX_ENVELOPE_BYTES)
        return DataInputStream(ByteArrayInputStream(encrypted)).use { input ->
            require(input.readInt() == MAGIC && input.readUnsignedByte() == VERSION)
            val mode = input.readUnsignedByte()
            require(mode == MODE_AES || mode == MODE_RSA)
            val wrappedSize = input.readInt()
            require(if (mode == MODE_AES) wrappedSize == 0 else wrappedSize == RSA_WRAPPED_BYTES)
            val wrapped = ByteArray(wrappedSize).also(input::readFully)
            val iv = ByteArray(IV_BYTES).also(input::readFully)
            val ciphertextSize = input.readInt()
            require(ciphertextSize in TAG_BYTES..(MAX_PLAINTEXT_BYTES + TAG_BYTES))
            require(ciphertextSize == input.available())
            val ciphertext = ByteArray(ciphertextSize).also(input::readFully)
            val store = keyStore()
            val key: SecretKey = if (mode == MODE_AES) {
                require(Build.VERSION.SDK_INT >= 23)
                store.getKey(alias(mode), null) as? SecretKey ?: throw GeneralSecurityException()
            } else {
                val privateKey = store.getKey(alias(mode), null) as? PrivateKey ?: throw GeneralSecurityException()
                val rawKey = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                    init(Cipher.DECRYPT_MODE, privateKey)
                    doFinal(wrapped)
                }
                try {
                    require(rawKey.size == 32)
                    SecretKeySpec(rawKey, "AES")
                } finally {
                    rawKey.fill(0)
                }
            }
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
                updateAAD(aad(mode))
                doFinal(ciphertext)
            }
        }
    }

    private fun alias(mode: Int) = "$aliasPrefix.${if (mode == MODE_AES) "aes" else "rsa"}.v1"

    private fun aad(mode: Int): ByteArray =
        "${context.packageName}:mmover-purchase-journal:$VERSION:$environment:$mode".toByteArray(Charsets.UTF_8)

    private fun serialize(value: PurchaseJournal): ByteArray = JSONObject().apply {
        put("version", VERSION)
        put("environment", value.environment)
        put("installationId", value.installationId)
        put("session", value.session?.let { session ->
            JSONObject().apply {
                put("accessToken", session.accessToken)
                put("email", session.email)
                put("expiresAtWallMs", session.expiresAtWallMs)
                put("absoluteExpiresAtWallMs", session.absoluteExpiresAtWallMs)
                put("userId", session.userId ?: JSONObject.NULL)
            }
        } ?: JSONObject.NULL)
        put("access", value.access?.let { access ->
            JSONObject().apply {
                put("environment", access.environment)
                put("productId", access.productId)
                put("userId", access.userId)
                put("deviceId", access.deviceId)
                put("checkedAtSeconds", access.checkedAtSeconds)
                put("offlineValidUntilSeconds", access.offlineValidUntilSeconds)
                put("receivedWallTimeMs", access.receivedWallTimeMs)
                put("receivedElapsedTimeMs", access.receivedElapsedTimeMs)
            }
        } ?: JSONObject.NULL)
        put("idempotencyKey", value.idempotencyKey ?: JSONObject.NULL)
        put("pendingInvoiceId", value.pendingInvoiceId ?: JSONObject.NULL)
    }.toString().toByteArray(Charsets.UTF_8)

    private fun deserialize(bytes: ByteArray): PurchaseJournal {
        require(bytes.size <= MAX_PLAINTEXT_BYTES)
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        require(json.getInt("version") == VERSION && json.getString("environment") == environment)
        val session = json.nullableObject("session")?.let {
            PurchaseSession(
                accessToken = it.getString("accessToken"),
                email = it.getString("email"),
                expiresAtWallMs = it.getLong("expiresAtWallMs"),
                absoluteExpiresAtWallMs = it.getLong("absoluteExpiresAtWallMs"),
                userId = it.nullableString("userId")
            )
        }
        val access = json.nullableObject("access")?.let {
            require(it.getString("environment") == environment)
            PaidAccess(
                environment = environment,
                productId = it.getString("productId"),
                userId = it.getString("userId"),
                deviceId = it.getString("deviceId"),
                checkedAtSeconds = it.getLong("checkedAtSeconds"),
                offlineValidUntilSeconds = it.getLong("offlineValidUntilSeconds"),
                receivedWallTimeMs = it.getLong("receivedWallTimeMs"),
                receivedElapsedTimeMs = it.getLong("receivedElapsedTimeMs")
            )
        }
        return PurchaseJournal(
            environment = environment,
            installationId = json.getString("installationId"),
            session = session,
            access = access,
            idempotencyKey = json.nullableString("idempotencyKey"),
            pendingInvoiceId = json.nullableString("pendingInvoiceId")
        )
    }

    private fun JSONObject.nullableObject(name: String): JSONObject? =
        if (isNull(name)) null else getJSONObject(name)

    private fun JSONObject.nullableString(name: String): String? =
        if (isNull(name)) null else getString(name)

    private fun readBytes(atomic: AtomicFile): ByteArray = atomic.openRead().use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_ENVELOPE_BYTES)
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    @RequiresApi(23)
    private object ModernKeys {
        fun getOrCreate(alias: String): SecretKey {
            val store = keyStore()
            if (store.containsAlias(alias)) {
                return store.getKey(alias, null) as? SecretKey ?: throw GeneralSecurityException()
            }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .setUserAuthenticationRequired(false)
                        .build()
                )
                generateKey()
            }
        }
    }

    @Suppress("DEPRECATION")
    private object LegacyKeys {
        fun getOrCreate(context: Context, alias: String): java.security.PublicKey {
            val store = keyStore()
            if (store.containsAlias(alias)) {
                return store.getCertificate(alias)?.publicKey ?: throw GeneralSecurityException()
            }
            val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.time
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }.time
            return KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").run {
                initialize(
                    KeyPairGeneratorSpec.Builder(context)
                        .setAlias(alias)
                        .setKeySize(2048)
                        .setSubject(X500Principal("CN=Mouse Mover purchases"))
                        .setSerialNumber(BigInteger.ONE)
                        .setStartDate(start)
                        .setEndDate(end)
                        .build()
                )
                generateKeyPair().public
            }
        }
    }

    private companion object {
        const val MAGIC = 0x4D4D4A50
        const val VERSION = 1
        const val MODE_AES = 1
        const val MODE_RSA = 2
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val TAG_BYTES = TAG_BITS / 8
        const val RSA_WRAPPED_BYTES = 256
        const val MAX_PLAINTEXT_BYTES = 256 * 1024
        const val MAX_ENVELOPE_BYTES = MAX_PLAINTEXT_BYTES + 1024
        val storageLock = Any()
        val random = SecureRandom()
        fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }
}
