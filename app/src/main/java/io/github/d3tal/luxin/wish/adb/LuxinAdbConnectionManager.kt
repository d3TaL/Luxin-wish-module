package io.github.d3tal.luxin.wish.adb

import android.content.Context
import android.os.Build
import android.sun.misc.BASE64Encoder
import android.sun.security.provider.X509Factory
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Singleton ADB over TLS connection manager backed by a persistent RSA-2048 X.509 identity
 * stored in app-private storage (valid for 10 years so one-time pairing persists).
 */
class LuxinAdbConnectionManager private constructor(
    private val appContext: Context
) : AbsAdbConnectionManager() {

    private var adbPrivateKey: PrivateKey
    private var adbCertificate: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        setThrowOnUnauthorised(true)
        setTimeout(15, TimeUnit.SECONDS)

        val loadedKey = runCatching { readPrivateKey(appContext) }.getOrNull()
        val loadedCert = runCatching { readCertificate(appContext) }.getOrNull()
        val certValid = (loadedCert as? X509Certificate)?.let { cert ->
            runCatching { cert.checkValidity(); true }.getOrDefault(false)
        } ?: false

        if (loadedKey != null && loadedCert != null && certValid) {
            adbPrivateKey = loadedKey
            adbCertificate = loadedCert
            DiagnosticLogStore.log(TAG, "Загружен сохранённый RSA-сертификат ADB")
        } else {
            DiagnosticLogStore.log(TAG, "Генерация новой пары ключей RSA-2048 + X.509 для ADB")
            val generated = generateIdentity()
            adbPrivateKey = generated.first
            adbCertificate = generated.second
            writePrivateKey(appContext, adbPrivateKey)
            writeCertificate(appContext, adbCertificate)
            setPairedFlag(appContext, false)
        }
    }

    override fun getPrivateKey(): PrivateKey = adbPrivateKey

    override fun getCertificate(): Certificate = adbCertificate

    override fun getDeviceName(): String = DEVICE_NAME

    fun regenerateIdentity() {
        runCatching { disconnect() }
        val generated = generateIdentity()
        adbPrivateKey = generated.first
        adbCertificate = generated.second
        writePrivateKey(appContext, adbPrivateKey)
        writeCertificate(appContext, adbCertificate)
        setPairedFlag(appContext, false)
        DiagnosticLogStore.log(TAG, "Ключи ADB перегенерированы; требуется повторное сопряжение")
    }

    companion object {
        private const val TAG = "ADB-Key"
        private const val DEVICE_NAME = "Luxin Wish Module"
        private const val KEY_FILE_NAME = "adb_private.key"
        private const val CERT_FILE_NAME = "adb_cert.pem"
        private const val PREFS_NAME = "luxin_wish_adb_prefs"
        private const val PREF_PAIRED = "is_paired"
        private const val TEN_YEARS_MS = 10L * 365L * 24L * 60L * 60L * 1000L

        @Volatile
        private var instance: LuxinAdbConnectionManager? = null

        fun getInstance(context: Context): LuxinAdbConnectionManager {
            return instance ?: synchronized(this) {
                instance ?: LuxinAdbConnectionManager(context.applicationContext).also {
                    instance = it
                }
            }
        }

        fun isPaired(context: Context): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val keyExists = File(context.applicationContext.filesDir, KEY_FILE_NAME).isFile
            val certExists = File(context.applicationContext.filesDir, CERT_FILE_NAME).isFile
            return prefs.getBoolean(PREF_PAIRED, false) && keyExists && certExists
        }

        fun setPairedFlag(context: Context, paired: Boolean) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putBoolean(PREF_PAIRED, paired).apply()
        }

        private fun generateIdentity(): Pair<PrivateKey, Certificate> {
            val kpg = KeyPairGenerator.getInstance("RSA")
            kpg.initialize(2048, SecureRandom())
            val keyPair = kpg.generateKeyPair()
            val pubKey = keyPair.public
            val privKey = keyPair.private

            val subject = "CN=$DEVICE_NAME"
            val sigAlg = "SHA512withRSA"
            val notBefore = Date(System.currentTimeMillis() - 60_000L)
            val notAfter = Date(System.currentTimeMillis() + TEN_YEARS_MS)

            val extensions = CertificateExtensions().apply {
                set(
                    "SubjectKeyIdentifier",
                    SubjectKeyIdentifierExtension(KeyIdentifier(pubKey).identifier)
                )
                set(
                    "PrivateKeyUsage",
                    PrivateKeyUsageExtension(notBefore, notAfter)
                )
            }

            val x500Name = X500Name(subject)
            val serial = SecureRandom().nextInt() and Int.MAX_VALUE
            val certInfo = X509CertInfo().apply {
                set("version", CertificateVersion(2))
                set("serialNumber", CertificateSerialNumber(if (serial == 0) 1 else serial))
                set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(sigAlg)))
                set("subject", CertificateSubjectName(x500Name))
                set("key", CertificateX509Key(pubKey))
                set("validity", CertificateValidity(notBefore, notAfter))
                set("issuer", CertificateIssuerName(x500Name))
                set("extensions", extensions)
            }

            val cert = X509CertImpl(certInfo)
            cert.sign(privKey, sigAlg)
            return privKey to cert
        }

        private fun readPrivateKey(context: Context): PrivateKey? {
            val file = File(context.filesDir, KEY_FILE_NAME)
            if (!file.isFile) return null
            val bytes = file.readBytes()
            val spec = PKCS8EncodedKeySpec(bytes)
            return KeyFactory.getInstance("RSA").generatePrivate(spec)
        }

        private fun writePrivateKey(context: Context, key: PrivateKey) {
            val file = File(context.filesDir, KEY_FILE_NAME)
            FileOutputStream(file).use { it.write(key.encoded) }
        }

        private fun readCertificate(context: Context): Certificate? {
            val file = File(context.filesDir, CERT_FILE_NAME)
            if (!file.isFile) return null
            FileInputStream(file).use { fis ->
                return CertificateFactory.getInstance("X.509").generateCertificate(fis)
            }
        }

        private fun writeCertificate(context: Context, cert: Certificate) {
            val file = File(context.filesDir, CERT_FILE_NAME)
            val encoder = BASE64Encoder()
            FileOutputStream(file).use { os ->
                os.write(X509Factory.BEGIN_CERT.toByteArray(StandardCharsets.UTF_8))
                os.write('\n'.code)
                encoder.encode(cert.encoded, os)
                os.write('\n'.code)
                os.write(X509Factory.END_CERT.toByteArray(StandardCharsets.UTF_8))
            }
        }
    }
}
