package com.bspblueprint.paalam.core

import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Letters that mean something in HTML and XML are written out, so a file's name is never read as part of the page. */
internal fun escape(s: String): String = buildString {
    for (c in s) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\'' -> append("&apos;")
        else -> if (c >= ' ' || c == '\t' || c == '\n') append(c)
    }
}

/**
 * The shared folders as web pages, for a phone, PC or TV that has a browser and no player app.
 * They show just what [library] holds, and have no way to change anything.
 */
internal class WebPages(private val library: MediaLibrary, private val phone: String, private val baseUrl: () -> String) {
    private fun ext(f: File) = extensionOf(f.name).filter { it.isLetterOrDigit() }

    private fun media(n: MediaNode) = "/media/${n.id}.${ext(n.file!!)}"

    /** The list of a folder, or null when there is no such folder now. */
    fun folder(id: String): String? {
        val node = library.node(id)?.takeIf { it.isFolder } ?: return null
        val inside = library.children(id)
        val rows = inside.joinToString("") { n ->
            val file = n.file ?: return@joinToString ""
            val kind = kindOf(file.name, n.isFolder)
            val small = if (kind == Kind.VIDEO || kind == Kind.IMAGE) "<img loading=\"lazy\" alt=\"\" src=\"/small/${n.id}-${file.lastModified()}\">" else ""
            val about = if (n.isFolder) "Folder" else formatSize(file.length())
            val to = if (n.isFolder) "/open/${n.id}" else "/play/${n.id}"
            "<a class=\"row\" href=\"$to\"><span class=\"pic ${kind.name.lowercase()}\">$small</span><span class=\"name\">${escape(n.title)}<small>$about</small></span></a>"
        }
        val title = if (id == "0") phone else node.title
        val list = rows.ifEmpty { "<p>Nothing to play here. On the phone, pick folders under Share.</p>" }
        return page(title, "${path(node)}<h1>${escape(title)}</h1><nav class=\"list\">$list</nav>")
    }

    /** The way up, as links. */
    private fun path(node: MediaNode): String {
        val up = generateSequence(library.node(node.parentId)) { library.node(it.parentId) }.toList().reversed()
        if (up.isEmpty()) return ""
        return "<p class=\"path\">" + up.joinToString(" › ") { "<a href=\"${if (it.id == "0") "/" else "/open/${it.id}"}\">${escape(if (it.id == "0") phone else it.title)}</a>" } + "</p>"
    }

    /** The page that plays one file, or null when it is gone. [agent] is what the browser says it is. */
    fun player(id: String, agent: String): String? {
        val node = library.node(id)?.takeIf { !it.isFolder } ?: return null
        val file = node.file ?: return null
        val kind = kindOf(file.name)
        val src = media(node)
        val show = when (kind) {
            Kind.VIDEO -> {
                val words = library.subtitleFor(node)?.let { "<track kind=\"subtitles\" label=\"Subtitles\" default src=\"/words/${it.id}.vtt\">" }.orEmpty()
                "<video id=\"it\" controls autoplay playsinline preload=\"metadata\" src=\"$src\">$words</video>"
            }
            Kind.AUDIO -> "<audio id=\"it\" controls autoplay preload=\"metadata\" src=\"$src\"></audio>"
            Kind.IMAGE -> "<img id=\"it\" class=\"photo\" alt=\"${escape(node.title)}\" src=\"$src\">"
            else -> return null
        }
        val same = library.children(node.parentId).filter { n -> n.file?.let { kindOf(it.name, n.isFolder) } == kind }
        val at = same.indexOfFirst { it.id == id }
        val before = same.getOrNull(at - 1)
        val next = if (at < 0) null else same.getOrNull(at + 1)
        val links = listOfNotNull(
            before?.let { "<a class=\"button\" href=\"/play/${it.id}\">‹ Previous</a>" },
            next?.let { "<a class=\"button\" id=\"next\" href=\"/play/${it.id}\">Next ›</a>" },
            if (kind == Kind.IMAGE) null else "<a class=\"button\" href=\"${vlc(node, agent)}\">Open in VLC</a>",
            "<a class=\"button\" href=\"/save/${node.id}.${ext(file)}\">Download</a>",
        ).joinToString("")
        val trouble = if (kind == Kind.IMAGE) "This browser can't show this picture. Download it instead." else "This browser can't play this file. Open it in VLC, or download it."
        return page(
            node.title,
            "${path(node)}<h1>${escape(node.title)}</h1>$show<p id=\"trouble\" hidden>$trouble</p><p class=\"buttons\">$links</p>",
            // Music and episodes go on by themselves.
            """var it=document.getElementById('it'),n=document.getElementById('next');
function bad(){document.getElementById('trouble').hidden=false}
it.addEventListener('error',bad);
if(it.error||(it.complete&&!it.naturalWidth))bad();
if(n)it.addEventListener('ended',function(){location.href=n.href});""",
        )
    }

    /** Hands the file to VLC in the way that each system understands. */
    private fun vlc(n: MediaNode, agent: String): String {
        val url = baseUrl() + media(n)
        return when {
            "Android" in agent -> "intent://${url.removePrefix("http://")}#Intent;scheme=http;type=${mimeOf(n.file!!.name)};package=org.videolan.vlc;S.title=${encode(n.title)};end"
            "iPhone" in agent || "iPad" in agent -> "vlc-x-callback://x-callback-url/stream?url=${encode(url)}"
            // A list with one entry: on a PC, VLC opens it.
            else -> "/list/${n.id}.m3u"
        }
    }

    fun gone(): String = page("Not here", "<h1>This isn't here any more</h1><p>The phone's list has changed.</p><p><a class=\"button\" href=\"/\">Show the list again</a></p>")

    /** Subtitles the way browsers want them. */
    fun words(id: String): String? {
        val file = library.node(id)?.takeIf { !it.isFolder }?.file?.takeIf { extensionOf(it.name) == "srt" && it.length() < 5_000_000 } ?: return null
        val bytes = file.readBytes()
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            // Older files are in the Western letters of Windows.
            String(bytes, charset("windows-1252"))
        }
        return "WEBVTT\n\n" + text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').replace(Regex("(\\d\\d:\\d\\d:\\d\\d),(\\d{3})"), "$1.$2")
    }

    private fun page(title: String, body: String, script: String = "") =
        "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>${escape(title)}</title><style>$STYLE</style></head><body>$body${if (script.isEmpty()) "" else "<script>$script</script>"}</body></html>"

    companion object {
        /** Nothing from elsewhere is ever loaded. */
        const val RULES = "Content-Security-Policy: default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'"

        fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        private const val STYLE = """
:root{color-scheme:light dark;--back:#f4faf8;--text:#14201d;--soft:#5b6b66;--card:#e1ece8;--main:#0f6b5c}
@media(prefers-color-scheme:dark){:root{--back:#0e1513;--text:#e6efec;--soft:#9fb0aa;--card:#1c2724;--main:#7fd8c4}}
*{box-sizing:border-box}
body{margin:0 auto;max-width:960px;padding:16px;background:var(--back);color:var(--text);font:17px/1.4 system-ui,sans-serif}
h1{font-size:22px;margin:8px 0 16px;overflow-wrap:anywhere}
a{color:var(--main)}
.path{margin:0;font-size:15px;overflow-wrap:anywhere}
.row{display:flex;align-items:center;gap:14px;padding:8px;border-radius:14px;color:inherit;text-decoration:none}
.row:hover,.row:focus{background:var(--card)}
.pic{flex:none;width:72px;height:54px;border-radius:10px;background:var(--card);overflow:hidden;display:flex;align-items:center;justify-content:center;color:var(--main);font-size:24px}
.pic img{width:100%;height:100%;object-fit:cover}
.folder::before{content:"\01F4C1"}.audio::before{content:"\266B"}
.name{min-width:0;overflow-wrap:anywhere}
small{display:block;color:var(--soft);font-size:14px}
video,.photo{display:block;width:100%;max-height:78vh;background:#000;border-radius:12px;object-fit:contain}
audio{width:100%}
.buttons{display:flex;flex-wrap:wrap;gap:10px}
.button{padding:10px 18px;border-radius:24px;background:var(--card);text-decoration:none}
#trouble{color:#c0392b}"""
    }
}
