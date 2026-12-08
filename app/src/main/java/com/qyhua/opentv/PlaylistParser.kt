/*
 * 功能描述：m3u/m3u8/txt 播放列表格式解析（含 GBK 识别、多地址备用）
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

object PlaylistParser {

    private val attrRe = Regex("(tvg-name|tvg-logo|tvg-chno|group-title)=\"([^\"]*)\"")
    private val leadNumRe = Regex("^(\\d{1,4})\\s*")

    fun parse(text: String): List<Channel> {
        if (text.isBlank()) return emptyList()
        return if (text.contains("#EXTINF") || text.contains("#EXTM3U")) parseM3u(text) else parseTxt(text)
    }

    private fun parseM3u(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name = ""
        var group = "未分类"
        var logo = ""
        var chno = 0
        var headers: HashMap<String, String> = HashMap()
        for (raw in text.split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF")) {
                name = ""; group = "未分类"; logo = ""; chno = 0; headers = HashMap()
                val comma = line.indexOf(',')
                val head = if (comma >= 0) line.substring(0, comma) else line
                val disp = if (comma >= 0) line.substring(comma + 1).trim() else ""
                for (m in attrRe.findAll(head)) {
                    when (m.groupValues[1]) {
                        "tvg-name" -> if (disp.isEmpty()) name = m.groupValues[2]
                        "tvg-logo" -> logo = m.groupValues[2]
                        "group-title" -> {
                            val g = m.groupValues[2]
                            if (g.isNotEmpty()) group = g
                        }
                        "tvg-chno" -> chno = m.groupValues[2].toIntOrNull() ?: 0
                    }
                }
                if (disp.isNotEmpty()) name = disp
            } else if (line.startsWith("#EXTVLCOPT")) {
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val k = line.substring(0, eq).removePrefix("#EXTVLCOPT:").trim().lowercase()
                    val v = line.substring(eq + 1).trim()
                    when (k) {
                        "http-user-agent" -> headers["User-Agent"] = v
                        "http-referrer", "http-referer" -> headers["Referer"] = v
                    }
                }
            } else if (!line.startsWith("#")) {
                val n = if (name.isNotEmpty()) name else guessName(line)
                out.add(Channel(n, line, group, logo, effectiveChno(chno, n), headers.toMap()))
                name = ""
            }
        }
        return out
    }

    /** txt：`组名,#genre#` 分组行 + `频道名,地址[#备用地址]` */
    private fun parseTxt(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var group = "未分类"
        for (raw in text.split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.contains("#genre#")) {
                val g = line.substringBefore("#genre#").trim().removeSuffix(",").trim()
                if (g.isNotEmpty()) group = g
                continue
            }
            if (line.startsWith("#")) continue
            val comma = line.indexOf(',')
            val urlPart: String
            val name: String
            if (comma <= 0) {
                // 纯 URL 行
                if (!isUrlish(line)) continue
                name = guessName(line)
                urlPart = line
            } else {
                name = line.substring(0, comma).trim()
                urlPart = line.substring(comma + 1).trim()
            }
            if (name.isEmpty() || urlPart.isEmpty()) continue
            val urls = urlPart.split('#', '$')
                .map { it.trim() }
                .filter { isUrlish(it) }
            for (u in urls) {
                out.add(Channel(name, u, group, "", effectiveChno(0, name), emptyMap()))
            }
        }
        return out
    }

    private fun isUrlish(s: String): Boolean =
        s.startsWith("http://") || s.startsWith("https://") || s.startsWith("rtmp") ||
                s.startsWith("rtsp") || s.startsWith("file://") || s.startsWith("udp://") || s.startsWith("rtp:")

    private fun effectiveChno(chno: Int, name: String): Int {
        if (chno > 0) return chno
        val m = leadNumRe.find(name) ?: return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }

    private fun guessName(url: String): String {
        val path = url.substringBefore('?').substringBefore('#')
        val tail = path.trimEnd('/').substringAfterLast('/')
        val cleaned = tail.substringBeforeLast('.').ifEmpty { tail }
        return if (cleaned.isNotEmpty() && cleaned.length <= 40) cleaned else "频道"
    }
}
