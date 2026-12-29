package com.example.kora.adb

import com.example.kora.adb.AtomicFiles
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Kora è‡ªå·±çš„ adb èº«ä»½:ä¸€æŠŠ RSA-2048 é’¥åŒ™ + è‡ªç­¾åè¯ä¹¦ã€‚é…å¯¹æ—¶æŠŠ [adbPublicKey] äº¤ç»™è®¾å¤‡,
 * ä¹‹åŽæ¯æ¬¡ TLS è¿žæŽ¥éƒ½å‡ºç¤º [certificate](è®¾å¤‡åªæ¯”å¯¹è¯ä¹¦é‡Œçš„å…¬é’¥)ã€‚
 */
class AdbIdentity(val keyPair: KeyPair, val name: String) {
    val publicKey: RSAPublicKey get() = keyPair.public as RSAPublicKey

    val certificate: X509Certificate by lazy { SelfSignedCertificate.create(keyPair) }

    /**
     * è®¾å¤‡ keystore é‡Œçš„ä¸€è¡Œ:base64(524 å­—èŠ‚å…¬é’¥ç»“æž„) + ç©ºæ ¼ + åå­—ã€‚
     * åå­—é‡Œä¸èƒ½æœ‰ç©ºç™½:ç³»ç»Ÿè®¾ç½®æŒ‰ç©ºç™½åˆ‡åˆ†è¿™ä¸€è¡Œ,åå­—å¸¦ç©ºæ ¼æ—¶ã€Œå·²é…å¯¹çš„è®¾å¤‡ã€é‡Œåˆ ä¸æŽ‰ã€‚
     */
    val adbPublicKey: String by lazy {
        Base64.getEncoder().encodeToString(AdbPublicKey.encode(publicKey)) + " " + name.replace(Regex("\\s"), "_")
    }

    companion object {
        /** æ–°é’¥åŒ™çš„å…¬å¼€æŒ‡æ•°:F4(65537)ã€‚è¯»å›žé’¥åŒ™æ—¶æ‹¿ä¸åˆ°æŒ‡æ•°å°±æŒ‰å®ƒè¡¥,å¹¶éªŒè¯è¡¥å¾—å¯¹ã€‚ */
        val PUBLIC_EXPONENT: BigInteger = RSAKeyGenParameterSpec.F4

        fun generate(name: String): AdbIdentity {
            val g = KeyPairGenerator.getInstance("RSA")
            g.initialize(RSAKeyGenParameterSpec(2048, PUBLIC_EXPONENT))
            return AdbIdentity(g.generateKeyPair(), name)
        }

        /**
         * ä»Žå­˜ä¸‹çš„ PKCS#8 è¯»å›žèº«ä»½ã€‚ä¸è¦æ±‚å¹³å°ç»™çš„æ˜¯å¸¦ CRT å‚æ•°çš„ç§é’¥:åªè¦æ˜¯ RSA ç§é’¥å°±å–æ¨¡æ•°,
         * å…¬å¼€æŒ‡æ•°æŒ‰ [publicExponent] æ‰¾ã€‚è¯»ä¸å‡ºæŠ› [AdbKeyUnreadableException]ã€‚
         */
        fun fromPkcs8(pkcs8: ByteArray, name: String): AdbIdentity {
            val kf = KeyFactory.getInstance("RSA")
            val priv = try {
                kf.generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            } catch (e: Exception) {
                throw AdbKeyUnreadableException("stored key is not valid PKCS#8", e)
            }
            val rsa = priv as? RSAPrivateKey ?: throw AdbKeyUnreadableException("stored key is not RSA (${priv.javaClass.simpleName})")
            val pub = kf.generatePublic(RSAPublicKeySpec(rsa.modulus, publicExponent(rsa, pkcs8))) as RSAPublicKey
            return AdbIdentity(KeyPair(pub, rsa), name)
        }

        /**
         * ç§é’¥å¯¹åº”çš„å…¬å¼€æŒ‡æ•°:å¹³å°ç»™äº† CRT å½¢å¼å°±ç›´æŽ¥ç”¨;å¦åˆ™ä»Ž PKCS#8 é‡Œçš„ RSAPrivateKey ç»“æž„è¯»;
         * ç»“æž„é‡Œæ²¡æœ‰(å†™çš„æ˜¯ 0)æ‰æŒ‰ [PUBLIC_EXPONENT] è¡¥,è¡¥ä¹‹å‰ç­¾ä¸€æ¬¡åéªŒä¸€æ¬¡,å¯¹ä¸ä¸Šå°±æŠ›,ä¸æ‹¿é”™çš„å…¬é’¥åŽ»è¿žã€‚
         */
        internal fun publicExponent(key: RSAPrivateKey, pkcs8: ByteArray): BigInteger {
            (key as? RSAPrivateCrtKey)?.publicExponent?.takeIf { it.signum() > 0 }?.let { return it }
            Pkcs8Rsa.publicExponent(pkcs8)?.takeIf { it.signum() > 0 }?.let { return it }
            if (!signsWith(key, PUBLIC_EXPONENT)) throw AdbKeyUnreadableException("cannot recover the public exponent of the stored key")
            return PUBLIC_EXPONENT
        }

        private fun signsWith(key: RSAPrivateKey, e: BigInteger): Boolean = runCatching {
            val pub = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(key.modulus, e))
            val data = "kora-adb-key-check".toByteArray()
            val sig = Signature.getInstance("SHA256withRSA").run { initSign(key); update(data); sign() }
            Signature.getInstance("SHA256withRSA").run { initVerify(pub); update(data); verify(sig) }
        }.getOrDefault(false)
    }
}

/** å·²å­˜çš„é’¥åŒ™åœ¨,å´è¯»ä¸å‡ºæ¥(è§£ä¸å¼€æˆ–è§£æžä¸äº†)ã€‚ä¸èƒ½æ‚„æ‚„æ¢æ–°çš„:è®¾å¤‡åªè®¤é…å¯¹æ—¶é‚£ä¸€æŠŠã€‚ */
class AdbKeyUnreadableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** é’¥åŒ™æ­¤åˆ»çš„çŠ¶å†µ(è¯Šæ–­ä¿¡æ¯ç”¨)ã€‚ */
enum class AdbKeyState {
    /** è¿™ä¸ªè¿›ç¨‹é‡Œè¿˜æ²¡ç”¨è¿‡é’¥åŒ™ã€‚ */
    NotLoaded,
    /** è¯»å›žäº†å·²å­˜çš„é‚£æŠŠã€‚ */
    Loaded,
    /** ä¹‹å‰æ²¡æœ‰(æˆ–é…å¯¹æ—¶æ¢æŽ‰äº†è¯»ä¸å‡ºçš„é‚£æŠŠ),æ–°å»ºäº†ä¸€æŠŠå¹¶å­˜ä¸‹ã€‚ */
    Created,
    /** å­˜ç€ä¸€æŠŠå´è¯»ä¸å‡ºæ¥:è¦é‡æ–°é…å¯¹ã€‚ */
    Unreadable,
}

/**
 * ä¸€ä¸ªè¿›ç¨‹é‡Œçš„ adb èº«ä»½åªæœ‰ä¸€ä»½:é…å¯¹å’Œè¿žæŽ¥æ‹¿åˆ°çš„ä¸€å®šæ˜¯åŒä¸€æŠŠé’¥åŒ™,ä¸ä¼šå› ä¸ºæŸæ¬¡è¯»å¤±è´¥å„ç”¨å„çš„ã€‚
 * åªæœ‰é…å¯¹([forPairing])ä¼šåœ¨å­˜ç€çš„é’¥åŒ™è¯»ä¸å‡ºæ—¶æ¢ä¸€æŠŠæ–°çš„(é…å¯¹æœ¬æ¥å°±ä¼šæŠŠæ–°é’¥åŒ™äº¤ç»™è®¾å¤‡);
 * è¿žæŽ¥([forConnect])é‡åˆ°è¯»ä¸å‡ºå°±æŠ› [AdbKeyUnreadableException],ç•Œé¢æ®æ­¤è¯·ç”¨æˆ·é‡æ–°é…å¯¹ã€‚
 */
class AdbIdentitySource(
    private val store: AdbKeyStore,
    private val name: () -> String,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    private var cached: AdbIdentity? = null

    @Volatile var state: AdbKeyState = AdbKeyState.NotLoaded
        private set

    /** æœ€è¿‘ä¸€æ¬¡è¯»ä¸å‡ºçš„åŽŸå› (è¯Šæ–­ä¿¡æ¯ç”¨);è¯»å¾—å‡ºæ—¶ä¸º nullã€‚ */
    @Volatile var problem: String? = null
        private set

    /** è¿žæŽ¥ç”¨:å·²å­˜çš„é‚£æŠŠ;ä¸€æŠŠéƒ½æ²¡æœ‰å°±æ–°å»ºå¹¶å­˜ä¸‹;å­˜ç€å´è¯»ä¸å‡ºå°±æŠ›,ä¸è¦†ç›–ã€‚ */
    @Synchronized
    fun forConnect(): AdbIdentity = cached ?: load()

    /** é…å¯¹ç”¨:å’Œ [forConnect] åŒä¸€æŠŠ;åªæœ‰å­˜ç€çš„è¯»ä¸å‡ºæ—¶,åœ¨è¿™é‡Œæ¢ä¸€æŠŠæ–°çš„å­˜ä¸‹(éšåŽçš„é…å¯¹ä¼šæŠŠå®ƒäº¤ç»™è®¾å¤‡)ã€‚ */
    @Synchronized
    fun forPairing(): AdbIdentity = cached ?: try {
        load()
    } catch (e: AdbKeyUnreadableException) {
        log("replacing the unreadable adb key for a new pairing", e)
        store.clear()
        create()
    }

    /** è§£é™¤é…å¯¹:é’¥åŒ™å’Œç¼“å­˜ä¸€èµ·åˆ æŽ‰,ä¸‹æ¬¡é…å¯¹ç”¨æ–°é’¥åŒ™ã€‚ */
    @Synchronized
    fun forget() {
        cached = null
        store.clear()
        state = AdbKeyState.NotLoaded
        problem = null
    }

    private fun load(): AdbIdentity {
        val bytes = try {
            store.read()
        } catch (e: AdbKeyUnreadableException) {
            throw unreadable(e)
        } ?: return create()
        val id = try {
            AdbIdentity.fromPkcs8(bytes, name())
        } catch (e: AdbKeyUnreadableException) {
            throw unreadable(e)
        }
        state = AdbKeyState.Loaded
        problem = null
        return id.also { cached = it }
    }

    private fun create(): AdbIdentity {
        val id = AdbIdentity.generate(name())
        store.write(id.keyPair.private.encoded)
        state = AdbKeyState.Created
        problem = null
        return id.also { cached = it }
    }

    private fun unreadable(e: AdbKeyUnreadableException): AdbKeyUnreadableException {
        state = AdbKeyState.Unreadable
        problem = generateSequence<Throwable>(e) { it.cause }.joinToString(" <- ") { it.message ?: it.javaClass.simpleName }.take(200)
        log("stored adb key is unreadable; pair again to replace it", e)
        return e
    }
}

/**
 * é’¥åŒ™(PKCS#8)çš„å­˜å–ã€‚App é‡Œç”¨ Android Keystore åŒ…ä¸€å±‚åŠ å¯†å­˜æ”¾ã€‚
 * [read] æ²¡å­˜è¿‡è¿”å›ž null;å­˜ç€å´è¯»ä¸å‡ºæŠ› [AdbKeyUnreadableException](ä¸¤è€…è¦åˆ†å¼€,åŽè€…ä¸èƒ½å½“ä½œæ²¡æœ‰)ã€‚
 */
interface AdbKeyStore {
    fun read(): ByteArray?
    fun write(pkcs8: ByteArray)
    fun clear()
}

/**
 * åŠ å¯†å­˜æ”¾åœ¨æ–‡ä»¶é‡Œçš„é’¥åŒ™:æ–‡ä»¶å†…å®¹ = 1 å­—èŠ‚ IV é•¿åº¦ + IV + AES-GCM å¯†æ–‡ã€‚
 * IV ç”± Cipher è‡ªå·±ç”Ÿæˆ(Android Keystore çš„å¯†é’¥ä¸è®¸è°ƒç”¨æ–¹æŒ‡å®š IV)ã€‚
 */
class WrappedKeyFile(private val file: File, private val wrappingKey: () -> SecretKey) : AdbKeyStore {
    override fun read(): ByteArray? {
        if (!file.isFile) return null
        return try {
            val b = file.readBytes()
            require(b.isNotEmpty()) { "key file is empty" }
            val ivLen = b[0].toInt() and 0xff
            require(b.size > 1 + ivLen) { "key file is truncated" }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, b.copyOfRange(1, 1 + ivLen)))
            c.doFinal(b, 1 + ivLen, b.size - 1 - ivLen)
        } catch (e: Exception) {
            throw AdbKeyUnreadableException("cannot unwrap ${file.name}", e)
        }
    }

    override fun write(pkcs8: ByteArray) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = c.iv
        val out = byteArrayOf(iv.size.toByte()) + iv + c.doFinal(pkcs8)
        file.parentFile?.mkdirs()
        check(AtomicFiles.write(file, out, durable = false, move = AtomicFiles.Move.Rename)) { "cannot write ${file.name}" }
    }

    override fun clear() {
        file.delete()
    }
}

/**
 * ä»Ž PKCS#8 é‡Œè¯» RSA å…¬å¼€æŒ‡æ•°:PrivateKeyInfo ::= SEQUENCE { version, algorithm, privateKey OCTET STRING },
 * privateKey é‡Œæ˜¯ RSAPrivateKey ::= SEQUENCE { version, modulus, publicExponent, ... }ã€‚ç»“æž„ä¸å¯¹è¿”å›ž nullã€‚
 */
internal object Pkcs8Rsa {
    fun publicExponent(pkcs8: ByteArray): BigInteger? = runCatching {
        val info = Der(pkcs8).read(0x30)
        val inner = Der(info).apply { read(0x02); read(0x30) }.read(0x04)
        val rsa = Der(Der(inner).read(0x30))
        rsa.read(0x02)
        rsa.read(0x02)
        BigInteger(rsa.read(0x02))
    }.getOrNull()

    /** åªå¤Ÿè¯»ä¸Šé¢é‚£å‡ å±‚çš„ DER:æŒ‰é¡ºåºå–æŒ‡å®šæ ‡ç­¾çš„å†…å®¹ã€‚ */
    private class Der(private val b: ByteArray) {
        private var pos = 0

        fun read(tag: Int): ByteArray {
            require((b[pos++].toInt() and 0xff) == tag) { "unexpected tag" }
            var len = b[pos++].toInt() and 0xff
            if (len >= 0x80) {
                val n = len and 0x7f
                require(n in 1..3) { "unsupported length" }
                len = 0
                repeat(n) { len = (len shl 8) or (b[pos++].toInt() and 0xff) }
            }
            require(pos + len <= b.size) { "truncated" }
            return b.copyOfRange(pos, pos + len).also { pos += len }
        }
    }
}

/**
 * adb çš„ RSA å…¬é’¥äºŒè¿›åˆ¶æ ¼å¼(å…¨éƒ¨å°ç«¯,å…± 524 å­—èŠ‚):
 * æ¨¡æ•°å­—æ•°(64)ã€n0inv = âˆ’1/n mod 2^32ã€æ¨¡æ•° nã€rr = (2^2048)^2 mod nã€å…¬å¼€æŒ‡æ•°ã€‚
 */
object AdbPublicKey {
    private const val WORDS = 64
    const val SIZE = 4 + 4 + WORDS * 4 * 2 + 4

    fun encode(key: RSAPublicKey): ByteArray {
        val n = key.modulus
        require(n.bitLength() == 2048) { "adb keys are RSA-2048" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32 - n.mod(r32).modInverse(r32)
        val rr = BigInteger.ONE.shiftLeft(2048 * 2).mod(n)
        val buf = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(WORDS)
        buf.putInt(n0inv.toInt())
        buf.put(EdPoint.toLe(n, 256))
        buf.put(EdPoint.toLe(rr, 256))
        buf.putInt(key.publicExponent.toInt())
        return buf.array()
    }
}

/** æœ€å°çš„è‡ªç­¾å X.509 v3 è¯ä¹¦(æ— æ‰©å±•):CN=Kora,1970-01-01 åˆ° 2099-12-31,SHA256withRSAã€‚ */
internal object SelfSignedCertificate {
    private val SHA256_WITH_RSA = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b)
    private val COMMON_NAME = byteArrayOf(0x55, 0x04, 0x03)

    fun create(keyPair: KeyPair): X509Certificate {
        val algId = seq(tlv(0x06, SHA256_WITH_RSA), tlv(0x05, ByteArray(0)))
        val name = seq(tlv(0x31, seq(tlv(0x06, COMMON_NAME), tlv(0x0c, "Kora".toByteArray()))))
        val validity = seq(tlv(0x17, "700101000000Z".toByteArray()), tlv(0x18, "20991231235959Z".toByteArray()))
        val tbs = seq(
            tlv(0xa0, tlv(0x02, byteArrayOf(2))),
            tlv(0x02, byteArrayOf(1)),
            algId, name, validity, name,
            keyPair.public.encoded,
        )
        val sig = Signature.getInstance("SHA256withRSA").run {
            initSign(keyPair.private)
            update(tbs)
            sign()
        }
        val der = seq(tbs, algId, tlv(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })

    internal fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val n = content.size
        when {
            n < 0x80 -> out.write(n)
            n < 0x100 -> { out.write(0x81); out.write(n) }
            n < 0x10000 -> { out.write(0x82); out.write(n ushr 8); out.write(n and 0xff) }
            else -> { out.write(0x83); out.write(n ushr 16); out.write((n ushr 8) and 0xff); out.write(n and 0xff) }
        }
        out.write(content)
        return out.toByteArray()
    }
}
