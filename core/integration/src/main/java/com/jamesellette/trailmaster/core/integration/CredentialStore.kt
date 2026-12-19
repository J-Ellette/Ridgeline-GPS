/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.integration

import java.nio.file.StandardCopyOption
import java.nio.file.Files
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/** Encrypts and decrypts small secrets. */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM with a key that lives in the Android Keystore: it never leaves the secure hardware (where
 * the phone has it), so a copy of the app's files is useless without the phone.
 */
class KeystoreSecretBox : SecretBox {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        }
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "ridgeline-integrations"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * Each connected provider's sign-in, encrypted, one file per provider in the app's no-backup folder
 * (sign-ins shouldn't travel to a new phone in a backup: the user connects again there).
 */
@Singleton
class CredentialStore @Inject constructor(@ApplicationContext context: Context, private val box: SecretBox) {
    private val dir = File(context.noBackupFilesDir, "integrations")

    fun save(providerId: String, credentials: Credentials) {
        dir.mkdirs()
        val json = JSONObject(credentials.values).toString().toByteArray(Charsets.UTF_8)
        val tmp = File(dir, "$providerId.part")
        tmp.writeBytes(box.seal(json))
        Files.move(tmp.toPath(), file(providerId).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The stored sign-in, or null if there's none or it can't be read (the key was lost: connect again). */
    fun load(providerId: String): Credentials? {
        val f = file(providerId)
        return runCatching { readStrict(f) }.getOrNull()
    }

    // Pending owner requests must survive a temporary keystore failure. Only a missing file is empty.
    internal fun loadStrict(providerId: String): Credentials? = readStrict(file(providerId))

    private fun readStrict(f: File): Credentials? {
        if (Files.notExists(f.toPath())) return null
        val o = JSONObject(String(box.open(f.readBytes()), Charsets.UTF_8))
        return Credentials(o.keys().asSequence().associateWith { o.getString(it) })
    }

    fun delete(providerId: String) {
        file(providerId).delete()
    }

    private fun file(providerId: String): File {
        require(providerId.matches(Regex("[a-z0-9-]+"))) { "Bad provider id" }
        return File(dir, "$providerId.bin")
    }
}
