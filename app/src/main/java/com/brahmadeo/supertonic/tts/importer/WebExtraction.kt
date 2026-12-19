package com.brahmadeo.supertonic.tts.importer

import android.content.Context
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.net.URI

data class ExtractedPage(
    val title: String,
    val byline: String?,
    val siteName: String?,
    val excerpt: String?,
    val paragraphs: List<String>
) {
    val characterCount: Int get() = paragraphs.sumOf { it.length }
}

/**
 * Offline article extraction inside the WebView: the bundled Mozilla Readability.js is injected
 * with `evaluateJavascript`, and a jsoup-based cleanup is the fallback for SPAs and custom novel
 * readers where Readability finds too little.
 */
object WebExtraction {
    const val MIN_CHARS = 150

    @Volatile private var readabilitySource: String? = null

    fun readabilityScript(context: Context): String {
        val lib = readabilitySource ?: context.assets.open("readability/Readability.js")
            .bufferedReader().use { it.readText() }.also { readabilitySource = it }
        return lib + """
;(function () {
  try {
    var clone = document.cloneNode(true);
    var article = new Readability(clone, { charThreshold: 300, keepClasses: false }).parse();
    if (!article) return JSON.stringify({ ok: false });
    return JSON.stringify({
      ok: true,
      title: article.title || document.title || '',
      byline: article.byline || '',
      siteName: article.siteName || '',
      excerpt: article.excerpt || '',
      content: article.content || ''
    });
  } catch (e) {
    return JSON.stringify({ ok: false, error: String(e) });
  }
})();
"""
    }

    const val FALLBACK_SCRIPT = """
(function () {
  return JSON.stringify({
    ok: true,
    title: document.title || '',
    html: document.documentElement ? document.documentElement.outerHTML : ''
  });
})();
"""

    const val SELECTION_SCRIPT = """
(function () {
  var s = window.getSelection ? window.getSelection().toString() : '';
  return JSON.stringify({ ok: true, title: document.title || '', text: s });
})();
"""

    /** evaluateJavascript returns the JS value JSON-encoded; our scripts return a JSON string. */
    fun decode(result: String?): JSONObject? = try {
        val outer = JSONTokener(result ?: "null").nextValue()
        when (outer) {
            is String -> JSONObject(outer)
            is JSONObject -> outer
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    fun fromReadability(json: JSONObject): ExtractedPage? {
        if (!json.optBoolean("ok")) return null
        val paragraphs = htmlToParagraphs(json.optString("content"))
        return ExtractedPage(
            title = json.optString("title").trim(),
            byline = json.optString("byline").trim().ifBlank { null },
            siteName = json.optString("siteName").trim().ifBlank { null },
            excerpt = json.optString("excerpt").trim().ifBlank { null },
            paragraphs = paragraphs
        )
    }

    fun fromFullHtml(json: JSONObject): ExtractedPage? {
        if (!json.optBoolean("ok")) return null
        val doc = Jsoup.parse(json.optString("html"))
        doc.select(
            "script,style,noscript,nav,footer,aside,header,form,iframe,svg,button,select,template," +
                "[role=navigation],[role=banner],[role=contentinfo],[aria-hidden=true]," +
                ".ad,.ads,.advert,.advertisement,.sidebar,.comments,.share,.social,.cookie,.newsletter"
        ).remove()
        val root: Element = doc.select("article").maxByOrNull { it.text().length }
            ?: doc.selectFirst("main")
            ?: doc.selectFirst("[role=main]")
            ?: doc.body()
        return ExtractedPage(
            title = json.optString("title").trim(),
            byline = null,
            siteName = null,
            excerpt = null,
            paragraphs = elementToParagraphs(root)
        )
    }

    fun fromSelection(json: JSONObject): ExtractedPage? {
        val text = json.optString("text")
        if (text.isBlank()) return null
        val paragraphs = text.split(Regex("\\n\\s*\\n|\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        return ExtractedPage(json.optString("title").trim(), null, null, null, paragraphs)
    }

    fun htmlToParagraphs(html: String): List<String> {
        if (html.isBlank()) return emptyList()
        return elementToParagraphs(Jsoup.parseBodyFragment(html).body())
    }

    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "li", "ul", "ol", "h1", "h2", "h3", "h4", "h5", "h6",
        "blockquote", "pre", "tr", "table", "figcaption", "dd", "dt", "dl", "header", "footer", "hr", "main"
    )

    /** Walks the DOM, turning block elements into paragraph boundaries. */
    private fun elementToParagraphs(root: Element): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() {
            val t = cur.toString().replace(Regex("[ \\t\\u00A0]+"), " ").trim()
            if (t.isNotEmpty()) out += t
            cur.setLength(0)
        }
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when {
                    node is TextNode -> cur.append(node.text())
                    node is Element && node.tagName() == "br" -> cur.append(' ')
                    node is Element && node.tagName() in BLOCK_TAGS -> flush()
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.tagName() in BLOCK_TAGS) flush()
            }
        }, root)
        flush()
        return out.filter { p -> p.any { it.isLetterOrDigit() } }
    }

    fun domainOf(url: String?): String? = runCatching {
        URI(url ?: return null).host?.removePrefix("www.")
    }.getOrNull()

    /** Turns typed text into a URL: adds https:// or falls back to a search. */
    fun normalizeInput(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return t
        val urlInText = Regex("https?://\\S+").find(t)?.value
        if (urlInText != null) return urlInText
        val looksLikeHost = !t.contains(' ') && t.contains('.') && !t.endsWith('.')
        return if (looksLikeHost) "https://$t" else "https://duckduckgo.com/html/?q=" + java.net.URLEncoder.encode(t, "UTF-8")
    }

    private val AD_HOSTS = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com", "amazon-adsystem.com",
        "taboola.com", "outbrain.com", "criteo.com", "criteo.net", "adnxs.com", "pubmatic.com",
        "rubiconproject.com", "scorecardresearch.com", "quantserve.com", "moatads.com", "adsrvr.org",
        "popads.net", "propellerads.com", "exoclick.com", "adsterra.com", "media.net", "zedo.com",
        "yieldmo.com", "openx.net", "casalemedia.com", "smartadserver.com", "hotjar.com"
    )

    fun isAdHost(host: String?): Boolean {
        if (host == null) return false
        val h = host.lowercase()
        return AD_HOSTS.any { h == it || h.endsWith(".$it") }
    }
}
