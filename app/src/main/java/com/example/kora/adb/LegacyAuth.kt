package com.example.kora.adb

import javax.crypto.Cipher

/**
 * adb è€å¼è®¤è¯çš„ç­¾å:è®¾å¤‡ç”¨ `RSA_verify(NID_sha1, token, â€¦)` æ ¸å¯¹,ä¹Ÿå°±æ˜¯æŠŠ token å½“æˆ SHA-1 æ‘˜è¦,
 * æŒ‰ PKCS#1 v1.5 ç­¾åæ ¼å¼(00 01 FFâ€¦ 00 + SHA-1 çš„ DigestInfo å‰ç¼€ + token)è¡¥é½åŽç”¨ç§é’¥åšä¸€æ¬¡ RSAã€‚
 * æ‰‹å·¥è¡¥é½å†ç”¨ NoPadding,JVM å’Œå®‰å“ä¸Šç»“æžœä¸€è‡´ã€‚
 */
object LegacyAuth {
    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )

    fun sign(identity: AdbIdentity, token: ByteArray): ByteArray {
        val size = (identity.publicKey.modulus.bitLength() + 7) / 8
        val payload = SHA1_PREFIX + token
        require(payload.size + 11 <= size) { "token too long: ${token.size}" }
        val padded = ByteArray(size)
        padded[1] = 0x01
        for (i in 2 until size - payload.size - 1) padded[i] = 0xff.toByte()
        payload.copyInto(padded, size - payload.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, identity.keyPair.private)
        return cipher.doFinal(padded)
    }
}
