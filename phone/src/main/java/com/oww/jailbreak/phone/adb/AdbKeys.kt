package com.oww.jailbreak.phone.adb

import android.content.Context
import io.github.muntashirakon.adb.KeyPair as AdbKeyPair
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/**
 * ADB 认证用的 RSA 密钥对（私钥 + 自签名证书）。
 *
 * 首次连接时 adbd 会发 20 字节 token，我们用私钥签名；adbd 不认这个指纹时
 * 会把公钥发给手表，手表弹出「允许 USB 调试」——点允许即可，之后自动记住。
 */
object AdbKeys {

    private const val KEY_FILE = "adbkey.pk8"
    private const val CERT_FILE = "adbkey.crt"

    fun loadOrCreate(ctx: Context): AdbKeyPair {
        val keyFile = File(ctx.filesDir, KEY_FILE)
        val certFile = File(ctx.filesDir, CERT_FILE)
        if (keyFile.isFile && certFile.isFile) {
            runCatching {
                val key = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(certFile.inputStream()) as X509Certificate
                return AdbKeyPair(key, cert)
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val kp = kpg.generateKeyPair()
        val cert = selfSigned(kp.private, kp.public as java.security.interfaces.RSAPublicKey)
        keyFile.writeBytes(kp.private.encoded)
        certFile.writeBytes(cert.encoded)
        return AdbKeyPair(kp.private, cert)
    }

    private fun selfSigned(priv: PrivateKey, pub: java.security.interfaces.RSAPublicKey): X509Certificate {
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=OWW Jailbreak")
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.valueOf(now),
            Date(now - 86_400_000L),
            Date(now + 10L * 365 * 86_400_000L),
            subject,
            pub,
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(priv)
        return JcaX509CertificateConverter().getCertificate(builder.build(signer))
    }
}
