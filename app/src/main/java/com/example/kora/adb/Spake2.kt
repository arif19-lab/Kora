package com.example.kora.adb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * adb æ— çº¿é…å¯¹ç”¨çš„ SPAKE2 å˜ä½“(edwards25519 + SHA-512)ã€‚å¿…é¡»å’Œè®¾å¤‡ä¸Šçš„å®žçŽ°é€å­—èŠ‚ä¸€è‡´:
 * - ç§é’¥ = (64 å­—èŠ‚éšæœºæ•° mod L) Ã— 8,ä¹˜ä»¥ä½™å› å­;
 * - å£ä»¤æ ‡é‡ = SHA-512(å£ä»¤) mod L,å†æŒ‰ä½Žä¸‰ä½ä¾æ¬¡åŠ  Lã€2Lã€4L,ä½¿å®ƒæˆä¸º 8 çš„å€æ•°(ä¸Žè®¾å¤‡ç«¯çš„åŽ†å²ä¿®æ­£ä¸€è‡´);
 * - å‘é€ P* = ç§é’¥Â·B + å£ä»¤æ ‡é‡Â·(ç”²æ–¹ç”¨ M,ä¹™æ–¹ç”¨ N);
 * - å…±äº«å¯†é’¥ = SHA-512(æ¯æ®µå¸¦ 8 å­—èŠ‚å°ç«¯é•¿åº¦å‰ç¼€:ç”²åã€ä¹™åã€ç”²æ¶ˆæ¯ã€ä¹™æ¶ˆæ¯ã€ç§é’¥Â·(Q* âˆ’ å£ä»¤æ ‡é‡Â·å¯¹æ–¹å¸¸é‡)ã€SHA-512(å£ä»¤))ã€‚
 * Mã€N ç”±å…¬å¼€ç§å­ä¸²æŽ¨å¯¼,è§ [SEED_M]/[SEED_N];æµ‹è¯•é‡Œé‡æ–°æŽ¨å¯¼å¹¶æ ¸å¯¹ã€‚
 */
class Spake2(
    private val role: Role,
    private val myName: ByteArray,
    private val theirName: ByteArray,
) {
    enum class Role { ALICE, BOB }

    private var privateKey: BigInteger? = null
    private var passwordScalar: BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var myMsg: ByteArray? = null
    private var done = false

    fun generateMessage(password: ByteArray, random: SecureRandom = SecureRandom()): ByteArray =
        generateMessage(password, ByteArray(64).also { random.nextBytes(it) })

    /** [seed] æ˜¯ 64 å­—èŠ‚éšæœºæ•°;åªæœ‰æµ‹è¯•ä¼ å…¥å›ºå®šå€¼ã€‚ */
    internal fun generateMessage(password: ByteArray, seed: ByteArray): ByteArray {
        check(myMsg == null) { "message already generated" }
        require(seed.size == 64)
        val priv = EdPoint.fromLe(seed).mod(EdPoint.L).shiftLeft(3)
        val hash = MessageDigest.getInstance("SHA-512").digest(password)
        var s = EdPoint.fromLe(hash).mod(EdPoint.L)
        if (s.testBit(0)) s += EdPoint.L
        if (s.testBit(1)) s += EdPoint.L.shiftLeft(1)
        if (s.testBit(2)) s += EdPoint.L.shiftLeft(2)
        val mask = (if (role == Role.ALICE) M else N).times(s)
        val msg = (EdPoint.BASE.times(priv) + mask).encode()
        privateKey = priv
        passwordScalar = s
        passwordHash = hash
        myMsg = msg
        return msg.copyOf()
    }

    /** è¿”å›ž 64 å­—èŠ‚å…±äº«å¯†é’¥;å¯¹æ–¹çš„ç‚¹ä¸åœ¨æ›²çº¿ä¸Šæ—¶æŠ› [IllegalArgumentException]ã€‚ */
    fun processMessage(theirMsg: ByteArray): ByteArray {
        val msg = checkNotNull(myMsg) { "generateMessage first" }
        check(!done) { "already processed" }
        require(theirMsg.size == 32) { "peer message must be 32 bytes" }
        val qStar = requireNotNull(EdPoint.decode(theirMsg)) { "peer point not on curve" }
        val peerMask = (if (role == Role.ALICE) N else M).times(passwordScalar!!)
        val shared = (qStar - peerMask).times(privateKey!!).encode()
        val sha = MessageDigest.getInstance("SHA-512")
        fun put(b: ByteArray) {
            val len = ByteArray(8)
            var l = b.size.toLong()
            for (i in 0 until 8) { len[i] = (l and 0xff).toByte(); l = l ushr 8 }
            sha.update(len)
            sha.update(b)
        }
        if (role == Role.ALICE) {
            put(myName); put(theirName); put(msg); put(theirMsg)
        } else {
            put(theirName); put(myName); put(theirMsg); put(msg)
        }
        put(shared)
        put(passwordHash!!)
        done = true
        return sha.digest()
    }

    companion object {
        const val SEED_M = "edwards25519 point generation seed (M)"
        const val SEED_N = "edwards25519 point generation seed (N)"
        internal val M = requireNotNull(EdPoint.decode(EdPoint.hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")))
        internal val N = requireNotNull(EdPoint.decode(EdPoint.hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")))

        /** ç”±ç§å­ä¸²æŽ¨å¯¼å¸¸é‡ç‚¹:SHA-256(ç§å­),è§£ä¸å‡ºç‚¹å°±å¯¹æ‘˜è¦å†å– SHA-256,ç›´åˆ°è½åœ¨æ›²çº¿ä¸Šã€‚ */
        internal fun derivePoint(seed: String): EdPoint {
            var v = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.US_ASCII))
            while (true) {
                EdPoint.decode(v)?.let { return it }
                v = MessageDigest.getInstance("SHA-256").digest(v)
            }
        }
    }
}
