package com.oww.jailbreak.phone.adb

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/**
 * ADB 认证用的 RSA 密钥。
 *
 * 私钥放在 AndroidKeyStore（不可导出），用 SHA1withRSA 对 adbd 发来的 20 字节
 * token 签名（PKCS#1 v1.5 + SHA1 DigestInfo，与 adbd 的 RSA_sign(NID_sha1) 一致）。
 * 公钥按 ADB 要求的 OpenSSH wire 格式编码后 base64 发送。
 */
class AdbKey {

    private val keyPair: KeyPair = loadOrCreate()

    private fun loadOrCreate(): KeyPair {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            gen.initialize(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY,
                )
                    .setDigests(KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setKeySize(2048)
                    .build(),
            )
            gen.generateKeyPair()
        }
        val entry = ks.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
        return KeyPair(entry.certificate.publicKey, entry.privateKey)
    }

    fun sign(token: ByteArray): ByteArray {
        val sig = Signature.getInstance("SHA1withRSA")
        sig.initSign(keyPair.private as PrivateKey)
        sig.update(token)
        return sig.sign()
    }

    /** base64(ssh-rsa wire blob) user@host —— adbd 的 AUTH RSAPUBLICKEY 格式。 */
    fun publicKeyString(): String {
        val pub = keyPair.public as RSAPublicKey
        val blob = sshBlob(pub)
        val encoded = Base64.getEncoder().encodeToString(blob)
        val name = "oww@phone"
        return "$encoded $name"
    }

    private fun sshBlob(pub: RSAPublicKey): ByteArray {
        val out = ByteArrayOutputStream()
        val type = "ssh-rsa".toByteArray()
        out.writeInt(type.size)
        out.write(type)
        out.writeMpint(pub.publicExponent)
        out.writeMpint(pub.modulus)
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeInt(v: Int) {
        write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
    }

    /** mpint：去掉前导 0，最高位为 1 时补一个 0。 */
    private fun ByteArrayOutputStream.writeMpint(value: BigInteger) {
        var bytes = value.toByteArray()
        if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes = bytes.copyOfRange(1, bytes.size)
        val pad = if (bytes.isNotEmpty() && (bytes[0].toInt() and 0x80) != 0) 1 else 0
        writeInt(bytes.size + pad)
        if (pad == 1) write(0)
        write(bytes)
    }

    companion object {
        private const val ALIAS = "oww_adb_key"
    }
}
