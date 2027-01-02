package com.bspblueprint.paalam.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val CDS = "urn:schemas-upnp-org:service:ContentDirectory:1"
private const val CMS = "urn:schemas-upnp-org:service:ConnectionManager:1"
private const val DLNA_FLAGS = "01700000000000000000000000000000"

/**
 * A small DLNA (UPnP AV) media server. VLC on a TV finds it under Browse > Local Network.
 * The same folders are there as web pages too, for anything with a browser.
 *
 * DLNA has no passwords: anyone on the same network can browse the shared folders while this is on.
 * It only reads, and only answers devices on the same network.
 */
class DlnaServer(
    private val lan: LanAddress,
    private val friendlyName: String,
    private val library: MediaLibrary,
    private val udn: String = "uuid:" + UUID.nameUUIDFromBytes("paalam:$friendlyName".toByteArray()),
    private val requestedPort: Int = 8895,
    private val announce: Boolean = true,
    /** Gives a small JPEG or PNG of a picture or video, for the web pages. */
    private val small: (File) -> ByteArray? = { null },
) {
    private var socket: ServerSocket? = null
    private var pool: ExecutorService? = null
    private var ssdp: Ssdp? = null

    var port: Int = 0
        private set

    val baseUrl: String get() = "http://${lan.host}:$port"

    /**
     * Everything shared, as one playlist. A TV that can't find the phone by itself
     * (some never can) opens this address instead.
     */
    val playlistUrl: String get() = "$baseUrl/tv.m3u"

    private val pages = WebPages(library, friendlyName) { baseUrl }

    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        try {
            s.bind(InetSocketAddress(lan.address, requestedPort))
        } catch (e: IOException) {
            s.bind(InetSocketAddress(lan.address, 0))
        }
        socket = s
        port = s.localPort
        val p = ThreadPoolExecutor(24, 24, 30, TimeUnit.SECONDS, LinkedBlockingQueue(64))
        p.allowCoreThreadTimeOut(true)
        pool = p
        thread(name = "dlna-accept", isDaemon = true) {
            while (!s.isClosed) {
                val client = try {
                    s.accept()
                } catch (e: IOException) {
                    break
                }
                if (!lan.isLocal(client.inetAddress)) {
                    client.close()
                    continue
                }
                try {
                    p.execute { serve(client) }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    client.close()
                }
            }
        }
        if (announce) ssdp = Ssdp(lan, udn, "$baseUrl/device.xml").also { it.start() }
    }

    fun stop() {
        ssdp?.stop()
        ssdp = null
        socket?.close()
        socket = null
        pool?.shutdownNow()
        pool = null
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private fun serve(client: Socket) {
        client.use {
            try {
                client.soTimeout = 30_000
                val input = BufferedInputStream(client.getInputStream())
                val out = BufferedOutputStream(client.getOutputStream(), 64 * 1024)
                val request = read(input) ?: return
                // Refuse requests addressed to some other name, so a web page can't reach the server through the browser.
                val host = request.headers["host"]
                if (host != null && host != "${lan.host}:$port") {
                    send(out, 403, "Forbidden")
                    return
                }
                route(request, out)
                out.flush()
            } catch (e: IOException) {
                // The player closed the connection, which it does on every seek.
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (line.isEmpty()) null else line.toString()
            if (c == '\n'.code) return line.toString().trimEnd('\r')
            line.append(c.toChar())
            if (line.length > 8192) throw IOException("Header too long")
        }
    }

    private fun read(input: InputStream): Request? {
        val first = readLine(input)?.split(' ') ?: return null
        if (first.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            if (headers.size > 100) throw IOException("Too many headers")
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > 64 * 1024) throw IOException("Request too large")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) break
            read += n
        }
        return Request(first[0], first[1].substringBefore('?'), headers, String(body, 0, read, Charsets.UTF_8))
    }

    private fun send(out: OutputStream, code: Int, status: String, type: String = "text/plain", body: String = "", extra: List<String> = emptyList(), head: Boolean = false) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Server: Android UPnP/1.0 Paalam/1.0\r\n")
            append("Connection: close\r\n")
            extra.forEach { append("$it\r\n") }
            append("\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (!head) out.write(bytes)
        out.flush()
    }

    private fun route(r: Request, out: OutputStream) {
        val xml = "text/xml; charset=\"utf-8\""
        val head = r.method == "HEAD"
        when {
            r.method == "SUBSCRIBE" -> send(out, 200, "OK", extra = listOf("SID: $udn-events", "TIMEOUT: Second-1800"))
            r.method == "UNSUBSCRIBE" -> send(out, 200, "OK")
            r.method == "POST" && r.path == "/control/cds" -> contentDirectory(r, out)
            r.method == "POST" && r.path == "/control/cms" -> connectionManager(r, out)
            r.method != "GET" && !head -> send(out, 405, "Method Not Allowed")
            r.path == "/tv.m3u" -> send(out, 200, "OK", "audio/x-mpegurl; charset=utf-8", playlist(), head = head)
            r.path == "/device.xml" -> send(out, 200, "OK", xml, deviceXml(), head = head)
            r.path == "/cds.xml" -> send(out, 200, "OK", xml, CDS_XML, head = head)
            r.path == "/cms.xml" -> send(out, 200, "OK", xml, CMS_XML, head = head)
            r.path.startsWith("/media/") -> media(r, out)
            else -> web(r, out, head)
        }
    }

    private fun web(r: Request, out: OutputStream, head: Boolean) {
        val html = "text/html; charset=utf-8"
        // Everything a page needs is in it, and it can't be put inside another site's page.
        val rules = listOf(WebPages.RULES, "X-Content-Type-Options: nosniff", "Referrer-Policy: no-referrer", "Cache-Control: no-store")
        val id = r.path.substringAfterLast('/').takeWhile { it.isDigit() }
        fun page(body: String?) =
            if (body != null) send(out, 200, "OK", html, body, rules, head) else send(out, 404, "Not Found", html, pages.gone(), rules, head)
        when {
            r.path == "/" -> page(pages.folder("0"))
            r.path.startsWith("/open/") -> page(pages.folder(id))
            r.path.startsWith("/play/") -> page(pages.player(id, r.headers["user-agent"].orEmpty()))
            r.path.startsWith("/save/") -> media(r, out, save = true)
            r.path.startsWith("/list/") -> {
                val n = library.node(id)?.takeIf { !it.isFolder }
                val file = n?.file
                if (n == null || file == null) page(null)
                else send(out, 200, "OK", "audio/x-mpegurl; charset=utf-8", "#EXTM3U\n${entry(n.title, n, file)}", listOf("Content-Disposition: attachment; filename=\"play.m3u\""), head)
            }
            r.path.startsWith("/words/") -> pages.words(id)?.let { send(out, 200, "OK", "text/vtt; charset=utf-8", it, head = head) } ?: page(null)
            r.path.startsWith("/small/") -> small(id, out, head)
            else -> page(null)
        }
    }

    private fun small(id: String, out: OutputStream, head: Boolean) {
        val file = library.node(id)?.takeIf { !it.isFolder }?.file
        val bytes = file?.let { runCatching { small(it) }.getOrNull() }
        if (bytes == null || bytes.size < 4) {
            send(out, 404, "Not Found", head = head)
            return
        }
        val type = if (bytes[0] == 0x89.toByte()) "image/png" else "image/jpeg"
        // The address holds the file's date, so a browser may keep it.
        out.write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: max-age=86400\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n".toByteArray())
        if (!head) out.write(bytes)
    }

    private fun entry(title: String, n: MediaNode, file: File) = "#EXTINF:-1,${title.map { if (it < ' ') ' ' else it }.joinToString("")}\n${mediaUrl(n, file)}\n"

    private fun playlist(): String = buildString {
        append("#EXTM3U\n")
        var left = PLAYLIST_LIMIT
        fun add(folder: String, prefix: String, depth: Int) {
            for (n in library.children(folder)) {
                if (left == 0) return
                val file = n.file ?: continue
                if (n.isFolder) {
                    if (depth < 8) add(n.id, "$prefix${n.title} / ", depth + 1)
                } else {
                    append(entry("$prefix${n.title}", n, file))
                    left--
                }
            }
        }
        add("0", "", 0)
    }

    private fun mediaUrl(n: MediaNode, file: File) = "$baseUrl/media/${n.id}.${extensionOf(file.name).filter { it.isLetterOrDigit() }}"

    private fun media(r: Request, out: OutputStream, save: Boolean = false) {
        val id = r.path.substringAfter('/').substringAfter('/').substringBefore('.')
        val file = library.node(id)?.takeIf { !it.isFolder }?.file
        if (file == null || !file.isFile) {
            send(out, 404, "Not Found")
            return
        }
        val size = file.length()
        var from = 0L
        var to = size - 1
        var partial = false
        val range = r.headers["range"]?.let { Regex("^bytes=(\\d*)-(\\d*)$").find(it.trim()) }
        if (range != null) {
            val a = range.groupValues[1].toLongOrNull()
            val b = range.groupValues[2].toLongOrNull()
            if (a != null) {
                from = a
                if (b != null) to = minOf(b, size - 1)
                partial = true
            } else if (b != null) {
                from = maxOf(0, size - b)
                partial = true
            }
            if (partial && (from >= size || from > to)) {
                send(out, 416, "Range Not Satisfiable", extra = listOf("Content-Range: bytes */$size"))
                return
            }
        }
        val length = if (size == 0L) 0L else to - from + 1
        val header = buildString {
            append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${mimeOf(file.name)}\r\n")
            append("Content-Length: $length\r\n")
            if (partial) append("Content-Range: bytes $from-$to/$size\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (save) append("Content-Disposition: attachment; filename*=UTF-8''${WebPages.encode(file.name)}\r\n")
            append("transferMode.dlna.org: ${if (mimeOf(file.name).startsWith("image/")) "Interactive" else "Streaming"}\r\n")
            append("contentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=$DLNA_FLAGS\r\n")
            append("Server: Android UPnP/1.0 Paalam/1.0\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.ISO_8859_1))
        if (r.method == "HEAD") return
        RandomAccessFile(file, "r").use { f ->
            f.seek(from)
            val buffer = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val n = f.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) break
                out.write(buffer, 0, n)
                left -= n
            }
        }
    }

    private fun contentDirectory(r: Request, out: OutputStream) {
        val action = r.headers["soapaction"].orEmpty().trim('"').substringAfter('#')
        when (action) {
            "Browse" -> browse(r.body, out)
            "GetSearchCapabilities" -> soap(out, CDS, action, "<SearchCaps></SearchCaps>")
            "GetSortCapabilities" -> soap(out, CDS, action, "<SortCaps></SortCaps>")
            "GetSystemUpdateID" -> soap(out, CDS, action, "<Id>1</Id>")
            else -> fault(out, 401, "Invalid Action")
        }
    }

    private fun connectionManager(r: Request, out: OutputStream) {
        when (val action = r.headers["soapaction"].orEmpty().trim('"').substringAfter('#')) {
            "GetProtocolInfo" -> soap(out, CMS, action, "<Source>http-get:*:video/mp4:*,http-get:*:video/x-matroska:*,http-get:*:audio/mpeg:*,http-get:*:audio/mp4:*,http-get:*:image/jpeg:*,http-get:*:*:*</Source><Sink></Sink>")
            "GetCurrentConnectionIDs" -> soap(out, CMS, action, "<ConnectionIDs>0</ConnectionIDs>")
            "GetCurrentConnectionInfo" -> soap(out, CMS, action, "<RcsID>-1</RcsID><AVTransportID>-1</AVTransportID><ProtocolInfo></ProtocolInfo><PeerConnectionManager></PeerConnectionManager><PeerConnectionID>-1</PeerConnectionID><Direction>Output</Direction><Status>OK</Status>")
            else -> fault(out, 401, "Invalid Action")
        }
    }

    private fun argument(body: String, name: String): String? =
        Regex("<(?:\\w+:)?$name(?:\\s[^>]*)?>(.*?)</(?:\\w+:)?$name>", RegexOption.DOT_MATCHES_ALL)
            .find(body)?.groupValues?.get(1)?.trim()

    private fun browse(body: String, out: OutputStream) {
        val id = argument(body, "ObjectID") ?: "0"
        val node = library.node(id)
        if (node == null) {
            fault(out, 701, "No such object")
            return
        }
        val metadata = argument(body, "BrowseFlag") == "BrowseMetadata"
        val start = argument(body, "StartingIndex")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val count = argument(body, "RequestedCount")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val all = if (metadata) listOf(node) else library.children(id)
        val page = all.drop(start).let { if (count > 0) it.take(count) else it }
        val didl = buildString {
            append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">")
            page.forEach { append(didl(it)) }
            append("</DIDL-Lite>")
        }
        soap(out, CDS, "Browse", "<Result>${escape(didl)}</Result><NumberReturned>${page.size}</NumberReturned><TotalMatches>${all.size}</TotalMatches><UpdateID>1</UpdateID>")
    }

    private fun didl(n: MediaNode): String {
        val title = escape(if (n.id == "0") friendlyName else n.title)
        if (n.isFolder) {
            return "<container id=\"${n.id}\" parentID=\"${n.parentId}\" restricted=\"1\" childCount=\"${library.children(n.id).size}\"><dc:title>$title</dc:title><upnp:class>object.container.storageFolder</upnp:class></container>"
        }
        val file = n.file ?: return ""
        val cls = when (kindOf(file.name)) {
            Kind.VIDEO -> "object.item.videoItem"
            Kind.AUDIO -> "object.item.audioItem.musicTrack"
            Kind.IMAGE -> "object.item.imageItem.photo"
            else -> "object.item"
        }
        val subtitle = library.subtitleFor(n)?.let {
            "<res protocolInfo=\"http-get:*:text/srt:*\">$baseUrl/media/${it.id}.srt</res>"
        }.orEmpty()
        return "<item id=\"${n.id}\" parentID=\"${n.parentId}\" restricted=\"1\"><dc:title>$title</dc:title><upnp:class>$cls</upnp:class>" +
            "<res protocolInfo=\"http-get:*:${mimeOf(file.name)}:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=$DLNA_FLAGS\" size=\"${file.length()}\">" +
            "${mediaUrl(n, file)}</res>$subtitle</item>"
    }

    private fun soap(out: OutputStream, service: String, action: String, inner: String) {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:${action}Response xmlns:u=\"$service\">$inner</u:${action}Response></s:Body></s:Envelope>"
        send(out, 200, "OK", "text/xml; charset=\"utf-8\"", body, listOf("EXT:"))
    }

    private fun fault(out: OutputStream, code: Int, text: String) {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail><UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>$code</errorCode><errorDescription>$text</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"
        send(out, 500, "Internal Server Error", "text/xml; charset=\"utf-8\"", body)
    }

    private fun deviceXml(): String = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
        "<root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>" +
        "<device><deviceType>urn:schemas-upnp-org:device:MediaServer:1</deviceType><friendlyName>${escape(friendlyName)}</friendlyName>" +
        "<manufacturer>Paalam</manufacturer><modelName>Paalam media server</modelName><modelNumber>1</modelNumber><UDN>$udn</UDN>" +
        "<dlna:X_DLNADOC>DMS-1.50</dlna:X_DLNADOC><serviceList>" +
        service(CDS, "ContentDirectory", "cds") + service(CMS, "ConnectionManager", "cms") +
        "</serviceList></device></root>"

    private fun service(type: String, id: String, short: String) =
        "<service><serviceType>$type</serviceType><serviceId>urn:upnp-org:serviceId:$id</serviceId><SCPDURL>/$short.xml</SCPDURL><controlURL>/control/$short</controlURL><eventSubURL>/event/$short</eventSubURL></service>"

    private companion object {
        /** More than anyone scrolls through with a TV remote, and it keeps the answer small. */
        const val PLAYLIST_LIMIT = 2000

        fun scpd(actions: Map<String, List<Pair<String, String>>>, variables: Map<String, String>): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?><scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>")
            actions.forEach { (name, args) ->
                append("<action><name>$name</name><argumentList>")
                args.forEach { (arg, variable) ->
                    val direction = if (arg.startsWith(">")) "in" else "out"
                    append("<argument><name>${arg.removePrefix(">")}</name><direction>$direction</direction><relatedStateVariable>$variable</relatedStateVariable></argument>")
                }
                append("</argumentList></action>")
            }
            append("</actionList><serviceStateTable>")
            variables.forEach { (name, type) -> append("<stateVariable sendEvents=\"no\"><name>$name</name><dataType>$type</dataType></stateVariable>") }
            append("</serviceStateTable></scpd>")
        }

        val CDS_XML = scpd(
            mapOf(
                "Browse" to listOf(
                    ">ObjectID" to "A_ARG_TYPE_ObjectID", ">BrowseFlag" to "A_ARG_TYPE_BrowseFlag", ">Filter" to "A_ARG_TYPE_Filter",
                    ">StartingIndex" to "A_ARG_TYPE_Index", ">RequestedCount" to "A_ARG_TYPE_Count", ">SortCriteria" to "A_ARG_TYPE_SortCriteria",
                    "Result" to "A_ARG_TYPE_Result", "NumberReturned" to "A_ARG_TYPE_Count", "TotalMatches" to "A_ARG_TYPE_Count", "UpdateID" to "A_ARG_TYPE_UpdateID",
                ),
                "GetSearchCapabilities" to listOf("SearchCaps" to "SearchCapabilities"),
                "GetSortCapabilities" to listOf("SortCaps" to "SortCapabilities"),
                "GetSystemUpdateID" to listOf("Id" to "SystemUpdateID"),
            ),
            mapOf(
                "A_ARG_TYPE_ObjectID" to "string", "A_ARG_TYPE_BrowseFlag" to "string", "A_ARG_TYPE_Filter" to "string", "A_ARG_TYPE_Index" to "ui4",
                "A_ARG_TYPE_Count" to "ui4", "A_ARG_TYPE_SortCriteria" to "string", "A_ARG_TYPE_Result" to "string", "A_ARG_TYPE_UpdateID" to "ui4",
                "SearchCapabilities" to "string", "SortCapabilities" to "string", "SystemUpdateID" to "ui4",
            ),
        )

        val CMS_XML = scpd(
            mapOf(
                "GetProtocolInfo" to listOf("Source" to "SourceProtocolInfo", "Sink" to "SinkProtocolInfo"),
                "GetCurrentConnectionIDs" to listOf("ConnectionIDs" to "CurrentConnectionIDs"),
            ),
            mapOf("SourceProtocolInfo" to "string", "SinkProtocolInfo" to "string", "CurrentConnectionIDs" to "string"),
        )
    }
}
