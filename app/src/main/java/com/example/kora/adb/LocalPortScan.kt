package com.example.kora.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap

/** è¿žæŽ¥ç«¯å£çš„ä¸€ä¸ªå€™é€‰:æœ¬æœºçš„å“ªä¸ªåœ°å€ã€å“ªä¸ªç«¯å£ã€‚ */
data class AdbEndpoint(val host: String, val port: Int)

/** Kora è‡ªå·±åœ¨æœ¬æœºå¼€ç€çš„ç›‘å¬ç«¯å£(å¦‚ç™»å½•å›žè°ƒ):æ‰«ç«¯å£æ—¶è·³è¿‡,å…å¾—è¿žåˆ°è‡ªå·±ã€‚ */
object OwnListeningPorts {
    private val ports = ConcurrentHashMap.newKeySet<Int>()
    fun add(port: Int) { ports += port }
    fun remove(port: Int) { ports -= port }
    fun snapshot(): Set<Int> = ports.toSet()
}

/** æ‰«æœ¬æœºç«¯å£çš„åº•å±‚åŠ¨ä½œ;æµ‹è¯•é‡Œæ¢æˆå‡çš„ã€‚ */
interface LocalPortScanner {
    /** [host] ä¸Š [ports] é‡Œå“ªäº›èƒ½å»ºç«‹ TCP è¿žæŽ¥(å‡åº),è·³è¿‡ [skip];[budgetMs] ç”¨å®Œå°±åœ,å·²æ‰¾åˆ°çš„ç…§ç»™ã€‚ */
    suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int>

    /** å‘ CNXNã€å¯¹æ–¹å›ž STLS æ‰ç®—æ— çº¿è°ƒè¯•çš„ adbd(åˆ«çš„æœåŠ¡ã€è‡ªå·±è¿žè‡ªå·±éƒ½ä¸ä¼šå›ž STLS)ã€‚ */
    fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean
}

/** ä¸€æ¬¡æœ¬æœºæ‰«æçš„ç»“æžœ:å‡ ä¸ªç«¯å£å¼€ç€ã€å‡ ä¸ªåƒ adbd(è¯Šæ–­ä¿¡æ¯åªè®°ä¸ªæ•°)ã€‚ */
data class ScanResult(val endpoints: List<AdbEndpoint>, val open: Int, val adb: Int)

/**
 * æ‰¾è¿žæŽ¥ç«¯å£çš„æœ€åŽä¸€æ‹›:å‰é¢å‡ ä¸ªæ¥æºéƒ½æ²¡ç»™å‡ºèƒ½è¿žä¸Šçš„ç«¯å£æ—¶,æ‰«æœ¬æœºè‡ªå·±çš„åœ°å€ã€‚
 * æ— çº¿è°ƒè¯•çš„ adbd ç›‘å¬ä¸€ä¸ªç³»ç»Ÿéšæ‰‹åˆ†é…çš„ç«¯å£,è½åœ¨ä¸´æ—¶ç«¯å£èŒƒå›´é‡Œ([range],è¯»ä¸åˆ°å°±ç”¨ [FALLBACK_RANGE])ã€‚
 * æŒ‰ [hosts] çš„é¡ºåºä¸€ä¸ªåœ°å€ä¸€ä¸ªåœ°å€æ‰«(å…ˆ 127.0.0.1,å†æœ¬æœº Wi-Fi åœ°å€;adbd å¯èƒ½åªç»‘å…¶ä¸­ä¸€ä¸ª),
 * æ¯ä¸ªå¼€ç€çš„ç«¯å£å‘ CNXN çœ‹å›žä¸å›ž STLS;ä¸€ä¸ªåœ°å€ä¸Šæœ‰åƒ adbd çš„å°±ä¸å†æ‰«ä¸‹ä¸€ä¸ªã€‚åªæ‰«æœ¬æœº,ä¸ç¢°åˆ«çš„è®¾å¤‡ã€‚
 * æ¯æ¬¡æ‰« [PORT_BATCH_SIZE] ä¸ªç«¯å£ã€æ‰«å®Œè¿™ä¸€æ®µå°±æ ¸å¯¹å…¶ä¸­å¼€ç€çš„;æ ¸å¯¹å‡ºåƒ adbd çš„å°±åœ,ä¸å†æ‰«åŽé¢çš„æ®µ,å¦åˆ™å†æ‰«ä¸‹ä¸€æ®µã€‚
 * æ‰«æå’Œæ ¸å¯¹åˆè®¡ä¸è¶…è¿‡ [budgetMs]ã€‚
 */
class LocalPortScan(
    private val scanner: LocalPortScanner,
    private val hosts: () -> List<String>,
    private val range: () -> IntRange = { FALLBACK_RANGE },
    private val ownPorts: () -> Set<Int> = OwnListeningPorts::snapshot,
    private val budgetMs: Long = 10_000,
    private val probeTimeoutMs: Int = 1_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** æ‰«ä¸€é;[skip] æ˜¯å‰é¢æ¥æºå·²ç»è¯•è¿‡çš„ç«¯å£ã€‚ */
    suspend fun scan(skip: Set<Int>): ScanResult {
        val deadline = now() + budgetMs
        val ports = range()
        val excluded = skip + ownPorts()
        val found = ArrayList<AdbEndpoint>()
        var open = 0
        hosts@ for (host in hosts().distinct()) {
            // åˆ†æ®µæ‰«ã€æ¯æ®µæ‰«å®Œé©¬ä¸Šæ ¸å¯¹:æ•´æ®µä¸€å£æ°”æ‰«å®Œå†æ ¸å¯¹,æ‰«å¾—æ…¢æ—¶é¢„ç®—å…¨èŠ±åœ¨æ‰«æä¸Š,æ—©å°±å¼€ç€çš„ adbd æ¥ä¸åŠæ ¸å¯¹
            var first = ports.first
            while (first <= ports.last) {
                val left = deadline - now()
                if (left <= 0) break@hosts
                val last = (first.toLong() + PORT_BATCH_SIZE - 1).coerceAtMost(ports.last.toLong()).toInt()
                val openPorts = scanner.openPorts(host, first..last, excluded, left)
                open += openPorts.size
                for (port in openPorts) {
                    if (now() >= deadline) break@hosts
                    if (scanner.speaksAdbTls(host, port, probeTimeoutMs)) found += AdbEndpoint(host, port)
                }
                // è¿™ä¸€æ®µé‡Œæ ¸å¯¹å‡º adbd å°±ä¸å†æ‰«åŽé¢çš„æ®µ,ä¹Ÿä¸å†æ‰«ä¸‹ä¸€ä¸ªåœ°å€
                if (found.isNotEmpty()) break@hosts
                if (last == ports.last) break
                first = last + 1
            }
        }
        return ScanResult(found, open, found.size)
    }

    companion object {
        /** ä¸€æ®µæ‰«å¤šå°‘ä¸ªç«¯å£å†æ ¸å¯¹ã€‚ */
        const val PORT_BATCH_SIZE = 1_024

        /** è¯»ä¸åˆ°ç³»ç»Ÿçš„ä¸´æ—¶ç«¯å£èŒƒå›´æ—¶æ‰«è¿™ä¸€æ®µ(è¦†ç›–å„ç‰ˆæœ¬å¸¸è§çš„è®¾ç½®)ã€‚ */
        val FALLBACK_RANGE = 30_000..65_535

        /**
         * è§£æž `/proc/sys/net/ipv4/ip_local_port_range`(ä¸¤ä¸ªæ•°,ç©ºç™½åˆ†éš”)ã€‚è¯»ä¸åˆ°ã€æ ¼å¼ä¸å¯¹æˆ–èŒƒå›´ä¸åˆç†æ—¶ç”¨ [FALLBACK_RANGE]ã€‚
         */
        fun parseRange(text: String?): IntRange {
            val nums = text?.trim()?.split(Regex("\\s+"))?.mapNotNull { it.toIntOrNull() } ?: return FALLBACK_RANGE
            if (nums.size != 2) return FALLBACK_RANGE
            val (lo, hi) = nums
            return if (lo in 1024..65_535 && hi in lo..65_535) lo..hi else FALLBACK_RANGE
        }
    }
}

/**
 * çœŸå®žçš„æ‰«æ:java.nio éžé˜»å¡žè¿žæŽ¥,åŒæ—¶æœ€å¤š [concurrency] ä¸ªåœ¨è¿ž,æ¯ä¸ªæœ€å¤šç­‰ [connectTimeoutMs]ã€‚
 * æœ¬æœºåœ°å€è¿žä¸ä¸Šçš„ç«¯å£ä¼šé©¬ä¸Šè¢«æ‹’,æ•´æ®µæ‰«ä¸‹æ¥å‡ ç§’é’Ÿã€‚åœ¨ IO çº¿ç¨‹ä¸Šè·‘,åç¨‹å–æ¶ˆæ—¶åœä¸‹ã€‚
 */
class NioPortScanner(
    private val concurrency: Int = 200,
    private val connectTimeoutMs: Long = 150,
) : LocalPortScanner {
    override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> = withContext(Dispatchers.IO) {
        val address = AdbHosts.ownAddress(host) ?: return@withContext emptyList()
        val ctx = currentCoroutineContext()
        sweep(address, ports, skip, System.currentTimeMillis() + budgetMs) { ctx.isActive }
    }

    private fun sweep(addr: InetAddress, ports: IntRange, skip: Set<Int>, deadline: Long, active: () -> Boolean): List<Int> {
        val open = TreeSet<Int>()
        val next = ports.iterator()
        Selector.open().use { selector ->
            val startedAt = HashMap<SelectionKey, Long>()
            try {
                while ((next.hasNext() || startedAt.isNotEmpty()) && System.currentTimeMillis() < deadline && active()) {
                    while (next.hasNext() && startedAt.size < concurrency) {
                        val port = next.nextInt()
                        if (port in skip) continue
                        val ch = SocketChannel.open()
                        try {
                            ch.configureBlocking(false)
                            if (ch.connect(InetSocketAddress(addr, port))) {
                                if (!selfConnected(ch, port)) open += port
                                ch.close()
                            } else {
                                startedAt[ch.register(selector, SelectionKey.OP_CONNECT, port)] = System.currentTimeMillis()
                            }
                        } catch (e: IOException) {
                            ch.close()
                        }
                    }
                    selector.select(SELECT_MS)
                    for (key in selector.selectedKeys()) {
                        val ch = key.channel() as SocketChannel
                        val ok = try { ch.finishConnect() } catch (e: IOException) { false }
                        if (ok && !selfConnected(ch, key.attachment() as Int)) open += key.attachment() as Int
                        startedAt.remove(key)
                        key.cancel()
                        ch.close()
                    }
                    selector.selectedKeys().clear()
                    val t = System.currentTimeMillis()
                    val late = startedAt.filterValues { t - it > connectTimeoutMs }.keys
                    for (key in late) {
                        startedAt.remove(key)
                        key.cancel()
                        key.channel().close()
                    }
                }
            } finally {
                for (key in startedAt.keys) runCatching { key.channel().close() }
            }
        }
        return open.toList()
    }

    /** æ‰«ä¸´æ—¶ç«¯å£èŒƒå›´æ—¶,ç³»ç»Ÿå¯èƒ½æ°å¥½ç»™è¿™æ¡è¿žæŽ¥åˆ†åˆ°åŒä¸€ä¸ªæœ¬åœ°ç«¯å£,äºŽæ˜¯è‡ªå·±è¿žä¸Šäº†è‡ªå·±ã€‚ */
    private fun selfConnected(ch: SocketChannel, port: Int): Boolean = runCatching {
        val s = ch.socket()
        s.localPort == port && s.localAddress == s.inetAddress
    }.getOrDefault(false)

    override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean = try {
        val target = AdbHosts.ownSocketAddress(host, port) ?: return false
        Socket().use { s ->
            s.connect(target, timeoutMs)
            if (s.localPort == port && s.localAddress == s.inetAddress) return false
            s.soTimeout = timeoutMs
            s.getOutputStream().apply {
                write(AdbMessage(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.MAX_PAYLOAD, HOST_BANNER).encode())
                flush()
            }
            AdbMessage.read(DataInputStream(s.getInputStream()), maxData = 4096)?.command == AdbMessage.STLS
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private companion object {
        const val SELECT_MS = 20L
        val HOST_BANNER = "host::\u0000".toByteArray(Charsets.US_ASCII)
    }
}
