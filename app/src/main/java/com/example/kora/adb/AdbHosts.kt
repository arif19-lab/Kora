package com.example.kora.adb

import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * adb åªè¿žæœ¬æœºè‡ªå·±:127/8ã€IPv6 å›žçŽ¯,æˆ–æœ¬æœºç½‘å¡ä¸Šçš„åœ°å€ã€‚
 *
 * è¿™é‡Œä¸æŠŠåŸŸåäº¤ç»™ç³»ç»Ÿè§£æžã€‚é™¤ç²¾ç¡®çš„ `localhost`(å¯å¸¦ä¸€ä¸ªæœ«å°¾ç‚¹,å›ºå®šæ˜ å°„åˆ° 127.0.0.1)å¤–,åªæ”¶æ•°å­—å­—é¢é‡;
 * è§£æžã€æ ¸å¯¹å’ŒéšåŽ Socket å®žé™…ä½¿ç”¨çš„æ˜¯åŒä¸€ä¸ª [InetAddress],ä¸å­˜åœ¨æ ¡éªŒåŽå†è§£æžåŽŸå­—ç¬¦ä¸²çš„é—´éš™ã€‚
 */
object AdbHosts {
    private val LOOPBACK4 = byteArrayOf(127, 0, 0, 1)

    private data class LocalInterface(
        val name: String,
        val index: Int,
        val addresses: List<InetAddress>,
    )

    /** è¿”å›žå·²æ ¸å¯¹ä¸ºæœ¬æœºçš„åœ°å€;åŸŸåã€éžæ³•å­—é¢é‡å’Œåˆ«çš„æœºå™¨çš„åœ°å€éƒ½è¿”å›ž nullã€‚å…¨ç¨‹ä¸åš DNSã€‚ */
    fun ownAddress(host: String): InetAddress? {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map {
                LocalInterface(it.name, it.index, it.inetAddresses.toList())
            }
        }.getOrDefault(emptyList())
        return ownAddress(host, interfaces)
    }

    /** è¿”å›žå¯ç›´æŽ¥äº¤ç»™ Socket çš„å·²è§£æžåœ°å€,è°ƒç”¨æ–¹ä¸å¾—å†ç”¨åŽŸ host å»º [InetSocketAddress]ã€‚ */
    fun ownSocketAddress(host: String, port: Int): InetSocketAddress? =
        ownAddress(host)?.let { InetSocketAddress(it, port) }

    private fun ownAddress(host: String, interfaces: List<LocalInterface>): InetAddress? {
        val address = parseLiteral(host, interfaces) ?: return null
        if (address.isLoopbackAddress || address.address.size == 4 && address.address[0] == 127.toByte()) return address
        return address.takeIf { target ->
            interfaces.any { nic -> nic.addresses.any { local -> sameAddress(target, local) } }
        }
    }

    private fun sameAddress(target: InetAddress, local: InetAddress): Boolean {
        if (!target.address.contentEquals(local.address)) return false
        // ä¸å¸¦ scope çš„å­—é¢é‡æŒ‰åœ°å€åŒ¹é…;å¸¦äº†çš„å¿…é¡»è½åˆ°åŒä¸€å—ç½‘å¡,ä¸èƒ½æ‹¿åŒååœ°å€çš„å¦ä¸€å—ç½‘å¡æ”¾è¡Œã€‚
        return target !is Inet6Address || local !is Inet6Address || target.scopeId == 0 || target.scopeId == local.scopeId
    }

    private fun parseLiteral(raw: String, interfaces: List<LocalInterface>): InetAddress? {
        var host = raw.trim()
        if (host.equals("localhost", ignoreCase = true) || host.equals("localhost.", ignoreCase = true)) {
            return InetAddress.getByAddress(null, LOOPBACK4)
        }
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        if (host.startsWith('[') || host.endsWith(']')) {
            if (!host.startsWith('[') || !host.endsWith(']') || host.length < 3) return null
            host = host.substring(1, host.length - 1)
            // æ–¹æ‹¬å·æ˜¯ IPv6 å­—é¢é‡å†™æ³•,ä¸æ˜¯ä»»æ„å­—ç¬¦ä¸²çš„é€šç”¨åŒ…è£…ã€‚
            if (':' !in host || '[' in host || ']' in host) return null
        }
        return if (':' in host) parseIpv6(host, interfaces) else parseIpv4(host)?.let { InetAddress.getByAddress(null, it) }
    }

    /** ä¸¥æ ¼å››æ®µåè¿›åˆ¶;ä¸æ”¶ç¼©å†™ã€åå…­è¿›åˆ¶ã€å…«è¿›åˆ¶æˆ–ä¸€ä¸ªæ•´æ•°è¡¨ç¤ºçš„ IPv4ã€‚ */
    private fun parseIpv4(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            val value = part.fold(0) { n, c -> n * 10 + (c - '0') }
            if (value > 255) return null
            out[i] = value.toByte()
        }
        return out
    }

    private fun parseIpv6(host: String, interfaces: List<LocalInterface>): InetAddress? {
        val percent = host.indexOf('%')
        if (percent >= 0 && host.indexOf('%', percent + 1) >= 0) return null
        val address = if (percent >= 0) host.substring(0, percent) else host
        val zone = if (percent >= 0) host.substring(percent + 1) else ""
        if (percent >= 0 && zone.isEmpty()) return null
        val scope = when {
            percent < 0 -> 0
            zone.all { it in '0'..'9' } -> zone.toLongOrNull()?.takeIf { it <= Int.MAX_VALUE }?.toInt() ?: return null
            else -> interfaces.firstOrNull { it.name == zone }?.index ?: return null
        }
        val bytes = ipv6Bytes(address) ?: return null
        // IPv4-mapped IPv6 ç»Ÿä¸€æˆ IPv4,ç¡®ä¿ 127/8 å’Œæœ¬æœºç½‘å¡æ¯”è¾ƒä¸ä¼šè¢« 16 å­—èŠ‚è¡¨ç¤ºç»•è¿‡ã€‚
        if (isIpv4Mapped(bytes)) {
            if (scope != 0) return null
            return InetAddress.getByAddress(null, bytes.copyOfRange(12, 16))
        }
        return Inet6Address.getByAddress(null, bytes, scope)
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean =
        (0 until 10).all { bytes[it] == 0.toByte() } && bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()

    /** è‡ªè¡Œå±•å¼€ IPv6,é¿å… InetAddress.getByName å³ä½¿å¯¹ç•¸å½¢æ•°å­—è¾“å…¥ä¹Ÿå¯èƒ½èµ°ç³»ç»Ÿåå­—è§£æžã€‚ */
    private fun ipv6Bytes(address: String): ByteArray? {
        if (address.isEmpty()) return null
        val halves = address.split("::")
        if (halves.size > 2) return null
        val compressed = halves.size == 2
        val left: List<Int>
        val right: List<Int>
        val whole: List<Int>
        if (compressed) {
            left = ipv6Groups(halves[0], allowIpv4 = false) ?: return null
            right = ipv6Groups(halves[1], allowIpv4 = true) ?: return null
            whole = left + right
            if (whole.size >= 8) return null
        } else {
            whole = ipv6Groups(address, allowIpv4 = true) ?: return null
            if (whole.size != 8) return null
            left = whole
            right = emptyList()
        }
        val out = ByteArray(16)
        fun write(groups: List<Int>, startGroup: Int) {
            for ((i, group) in groups.withIndex()) {
                out[(startGroup + i) * 2] = (group ushr 8).toByte()
                out[(startGroup + i) * 2 + 1] = group.toByte()
            }
        }
        if (compressed) {
            write(left, 0)
            write(right, 8 - right.size)
        } else {
            write(whole, 0)
        }
        return out
    }

    /** è¿”å›ž 16 ä½ç»„;æœ«å°¾åµŒå…¥å¼ IPv4 å ä¸¤ç»„ã€‚ */
    private fun ipv6Groups(text: String, allowIpv4: Boolean): List<Int>? {
        if (text.isEmpty()) return emptyList()
        val parts = text.split(':')
        if (parts.any { it.isEmpty() }) return null
        val groups = ArrayList<Int>(8)
        for ((i, part) in parts.withIndex()) {
            if ('.' in part) {
                if (!allowIpv4 || i != parts.lastIndex) return null
                val ipv4 = parseIpv4(part) ?: return null
                groups += ((ipv4[0].toInt() and 0xff) shl 8) or (ipv4[1].toInt() and 0xff)
                groups += ((ipv4[2].toInt() and 0xff) shl 8) or (ipv4[3].toInt() and 0xff)
            } else {
                if (part.length > 4 || part.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
                groups += part.toInt(16)
            }
        }
        return groups.takeIf { it.size <= 8 }
    }
}
