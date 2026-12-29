package com.example.kora.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** ä¸Šæ¬¡è¿žä¸Šçš„æ— çº¿è°ƒè¯•ç«¯å£(App ç§æœ‰å­˜å‚¨)ã€‚ */
interface PortCache {
    fun load(): Int?
    fun save(port: Int)
}

/**
 * ä¸€æ¬¡æ‰¾è¿žæŽ¥ç«¯å£å„æ¥æºç»™å‡ºäº†å‡ ä¸ªå€™é€‰(ä¸å«ç«¯å£æœ¬èº«,è¯Šæ–­ä¿¡æ¯ç”¨)ã€‚
 * [scanned] ä¸ºçœŸæ—¶æ‰«è¿‡æœ¬æœº:[scanOpen] ä¸ªç«¯å£å¼€ç€,å…¶ä¸­ [scanAdb] ä¸ªåƒ adbd;[manual] æ˜¯è¿™æ¬¡å¸¦ç€ç”¨æˆ·å¡«çš„ç«¯å£ã€‚
 */
data class ConnectCandidates(
    val property: Int,
    val mdns: Int,
    val cache: Int,
    val connected: Boolean,
    val scanned: Boolean = false,
    val scanOpen: Int = 0,
    val scanAdb: Int = 0,
    val manual: Boolean = false,
)

/**
 * æ‰¾æœ¬æœºæ— çº¿è°ƒè¯•çš„è¿žæŽ¥ç«¯å£å¹¶è¿žä¸Šã€‚æŒ‰é¡ºåºè¯•,å“ªä¸ªè¿žä¸Šå°±åœ:ä¸Šæ¬¡è¿žä¸Šçš„ç«¯å£ã€ç³»ç»Ÿå±žæ€§(è¯»å¾—åˆ°æ‰ç”¨)ã€mDNS æŸ¥åˆ°çš„æ¯ä¸€ä¸ªã€
 * æ‰«æœ¬æœºç«¯å£([scan],å‰é¢éƒ½ä¸è¡Œæ—¶æ‰æ‰«)ã€ç”¨æˆ·åœ¨å¼•å¯¼é¡µå¡«çš„ç«¯å£([manual])ã€‚
 * åªé  mDNS ä¸è¡Œ:adbd åªåœ¨æ‰“å¼€æ— çº¿è°ƒè¯•æ—¶ç™»è®°ä¸€æ¬¡æœåŠ¡,mDNS å®ˆæŠ¤è¿›ç¨‹é‡å¯åŽç™»è®°å°±æ²¡äº†,æœ‰çš„ç½‘ç»œè¿˜æ‹¦ç€ç»„æ’­;
 * mDNS ä¹Ÿå¯èƒ½åŒæ—¶æŸ¥åˆ°å·²ç»å¤±æ•ˆçš„æ—§ç«¯å£,æ‰€ä»¥æŸ¥åˆ°å‡ ä¸ªè¯•å‡ ä¸ªã€‚ç¼“å­˜çš„ç«¯å£å¤±æ•ˆæ—¶è¢«æ‹’å¾—å¾ˆå¿«,æ‰€ä»¥æŽ’ç¬¬ä¸€ã€‚
 * ç”¨æˆ·å¡«äº†ç«¯å£å°±ä¸å†æ‰«(ä¹‹å‰å°±æ˜¯æ‰«ä¸åˆ°æ‰è®©å¡«çš„),ç›´æŽ¥è¯•å®ƒã€‚
 * TLS ä¸Šè¢«æ‹’(UNAUTHORIZEDã€TLS_FAILED)ä¸ä¸€å®šæ˜¯é’¥åŒ™ä¸å¯¹:æœ‰çš„ç³»ç»Ÿè®©å¦ä¸€ä¸ªæœåŠ¡å…ˆæŽ¥ä½åŒä¸€ç«¯å£çš„ç¬¬ä¸€æ¬¡ TLS æ¡æ‰‹,
 * å¯¹è°çš„è¯ä¹¦éƒ½æ‹’,ç´§æŽ¥ç€å†è¿žæ‰è½åˆ° adbdã€‚æ‰€ä»¥åŒä¸€ç«¯å£éš” [tlsRetryDelayMs] å†è¯•ä¸€æ¬¡,è¿˜ä¸è¡Œå°±æŽ¥ç€è¯•å…¶ä½™å€™é€‰;
 * åªæœ‰è¯•ééƒ½è¿žä¸ä¸Šã€ä¸”æœ‰ç«¯å£è¿™æ ·æ‹’äº†æˆ‘ä»¬,æ‰æŠ¥ UNAUTHORIZED(è¦é‡æ–°é…å¯¹)ã€‚æœ‰ç«¯å£æ‹’äº†æˆ‘ä»¬ä¹Ÿç…§æ ·æ‰«æœ¬æœºç«¯å£(è·³è¿‡å·²è¯•è¿‡çš„):
 * ç¼“å­˜ã€å±žæ€§ã€mDNS ç»™çš„å¯èƒ½æ˜¯æ—§ç«¯å£,ä¸Šé¢è¿˜æœ‰æœåŠ¡å›žè¯å´ä¸è®¤å½“å‰é’¥åŒ™,è€Œ adbd å·²ç»æ¢åˆ°åˆ«çš„ç«¯å£ä¸Šäº†ã€‚
 * æ‰«ææœ‰æ—¶é—´ä¸Šé™,æ‰«ä¸åˆ°åˆ«çš„æ‰æŠ¥ UNAUTHORIZEDã€‚
 */
class AdbConnectPort(
    private val property: () -> Int?,
    private val finder: AdbServiceFinder,
    private val cache: PortCache,
    private val mdnsTimeoutMs: Long = 3_000,
    /** æ¯æ¬¡è¿žæŽ¥ç»“æŸ(è¿žä¸Šæˆ–å¤±è´¥)æŠ¥ä¸€æ¬¡å„æ¥æºçš„å€™é€‰ä¸ªæ•°ã€‚ */
    private val report: (ConnectCandidates) -> Unit = {},
    private val scan: LocalPortScan? = null,
    /** ç”¨æˆ·è¿™æ¬¡å¡«çš„ç«¯å£;æ²¡å¡«ä¸º nullã€‚ */
    private val manual: () -> Int? = { null },
    /** å¼€å§‹ã€ç»“æŸæ‰«æœ¬æœºç«¯å£æ—¶å„æŠ¥ä¸€æ¬¡(ç•Œé¢æ˜¾ç¤ºã€Œæ­£åœ¨æœ¬æœºæŸ¥æ‰¾â€¦ã€)ã€‚ */
    private val scanning: (Boolean) -> Unit = {},
    private val localHost: String = LOCALHOST,
    private val tlsRetryDelayMs: Long = 300,
) {
    /** ç”¨ [open] ä¾æ¬¡è¯•å€™é€‰,è¿”å›žç¬¬ä¸€ä¸ªè¿žä¸Šçš„ç»“æžœ;ä¸€ä¸ªéƒ½è¿žä¸ä¸Šæ—¶æŠ›æœ‰ç«¯å£æ‹’äº†æˆ‘ä»¬çš„ UNAUTHORIZED,å¦åˆ™æŠ›æœ€åŽä¸€ä¸ªé”™ã€‚ */
    suspend fun <T> connect(open: (host: String, port: Int) -> T): T {
        val tried = HashSet<AdbEndpoint>()
        val triedPorts = HashSet<Int>()
        var last: AdbConnectionException? = null
        var rejected: AdbConnectionException? = null
        val manualPort = manual()?.takeIf { it in 1..65535 }
        var scanResult: ScanResult? = null
        fun local(vararg ports: Int?) = ports.filterNotNull().map { AdbEndpoint(localHost, it) }
        val sources: List<suspend () -> List<AdbEndpoint>> = listOf(
            { local(cache.load()) },
            { local(property()) },
            { finder.findPorts(AdbServiceTypes.CONNECT, mdnsTimeoutMs).map { AdbEndpoint(localHost, it) } },
            {
                if (scan == null || manualPort != null) emptyList() else {
                    scanning(true)
                    try {
                        scan.scan(triedPorts).also { scanResult = it }.endpoints
                    } finally {
                        scanning(false)
                    }
                }
            },
            { local(manualPort) },
        )
        val counts = IntArray(sources.size)
        var connected = false
        try {
            for ((i, source) in sources.withIndex()) {
                // è¯»ä¸åˆ°çš„æ¥æº(å±žæ€§è¢«æ‹¦ã€mDNS èµ·ä¸æ¥)å½“ä½œæ²¡æœ‰,ä¸ç®—å¤±è´¥
                val endpoints = try {
                    source()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                counts[i] = endpoints.size
                for (ep in endpoints) {
                    if (ep.port !in 1..65535 || !tried.add(ep)) continue
                    triedPorts += ep.port
                    var retried = false
                    while (true) {
                        try {
                            return open(ep.host, ep.port).also { cache.save(ep.port); connected = true }
                        } catch (e: AdbConnectionException) {
                            // åœ°å€ç­–ç•¥å¤±è´¥ä¸æ˜¯è¿™ä¸ªç«¯å£æš‚æ—¶ä¸å¯ç”¨:ä¸èƒ½æ¢ç«¯å£ç»§ç»­,æ›´ä¸èƒ½ç¨åŽè‡ªåŠ¨é‡è¯•ã€‚
                            if (e.reason == AdbConnectionException.Reason.NOT_LOCAL) throw e
                            val tls = e.reason == AdbConnectionException.Reason.UNAUTHORIZED ||
                                e.reason == AdbConnectionException.Reason.TLS_FAILED
                            if (tls && !retried) {
                                retried = true
                                delay(tlsRetryDelayMs)
                                continue
                            }
                            if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) rejected = e
                            last = e
                            break
                        }
                    }
                }
            }
            throw rejected ?: last ?: AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "no wireless debugging port found")
        } finally {
            val s = scanResult
            report(
                ConnectCandidates(
                    property = counts[1], mdns = counts[2], cache = counts[0], connected = connected,
                    scanned = s != null, scanOpen = s?.open ?: 0, scanAdb = s?.adb ?: 0, manual = manualPort != null,
                ),
            )
        }
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        /** `adb tcpip` æ‰“å¼€çš„æœ¬æœºç«¯å£(USB å¯åŠ¨å‘½ä»¤é‡Œç”¨çš„å°±æ˜¯å®ƒ)ã€‚ */
        const val TCPIP_PORT = 5555
    }
}
