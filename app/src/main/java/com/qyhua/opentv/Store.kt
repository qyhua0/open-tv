/*
 * 功能描述：订阅与频道列表的本地持久化存储
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

const val TAG = "OpenTV"
const val DEFAULT_UA =
    "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

object Store {

    // ---------- 源列表 ----------

    private fun sourcesFile(ctx: Context) = File(ctx.filesDir, "sources.json")
    private fun channelsFile(ctx: Context, id: String) = File(ctx.filesDir, "channels_$id.json")
    fun playlistDir(ctx: Context): File {
        val d = File(ctx.filesDir, "playlists")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun loadSources(ctx: Context): MutableList<Source> {
        val out = mutableListOf<Source>()
        val f = sourcesFile(ctx)
        if (!f.exists()) return out
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Source(o.optString("id"), o.optString("name"), o.optString("url"), o.optString("path")))
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadSources", e)
        }
        return out
    }

    fun saveSources(ctx: Context, list: List<Source>) {
        val arr = JSONArray()
        for (s in list) {
            val o = JSONObject()
            o.put("id", s.id); o.put("name", s.name); o.put("url", s.url); o.put("path", s.path)
            arr.put(o)
        }
        sourcesFile(ctx).writeText(arr.toString())
    }

    // ---------- 频道缓存 ----------

    fun saveChannels(ctx: Context, id: String, list: List<Channel>) {
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject()
            o.put("n", c.name); o.put("u", c.url); o.put("g", c.group); o.put("l", c.logo); o.put("c", c.chno)
            if (c.headers.isNotEmpty()) {
                val h = JSONObject()
                for ((k, v) in c.headers) h.put(k, v)
                o.put("h", h)
            }
            arr.put(o)
        }
        channelsFile(ctx, id).writeText(arr.toString())
    }

    fun loadChannels(ctx: Context, id: String): List<Channel> {
        val f = channelsFile(ctx, id)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Channel>()
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val map = HashMap<String, String>()
                val h = o.optJSONObject("h")
                if (h != null) {
                    val keys = h.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        map[k] = h.getString(k)
                    }
                }
                out.add(Channel(o.optString("n"), o.optString("u"), o.optString("g", "未分类"),
                        o.optString("l"), o.optInt("c"), map))
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadChannels", e)
        }
        return out
    }

    // ---------- prefs ----------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("opentv", Context.MODE_PRIVATE)

    fun activeSourceId(ctx: Context): String = prefs(ctx).getString("active", "") ?: ""
    fun setActiveSourceId(ctx: Context, id: String) { prefs(ctx).edit().putString("active", id).apply() }

    fun lastChannelKey(ctx: Context): String = prefs(ctx).getString("lastKey", "") ?: ""
    fun setLastChannelKey(ctx: Context, key: String) { prefs(ctx).edit().putString("lastKey", key).apply() }

    fun favs(ctx: Context): MutableSet<String> =
        HashSet(prefs(ctx).getStringSet("favs", emptySet()) ?: emptySet())

    fun setFavs(ctx: Context, set: Set<String>) {
        prefs(ctx).edit().putStringSet("favs", set).apply()
    }

    // ---------- 网络 ----------

    @Volatile
    private var trustAllDone = false

    /**
     * 第三方直播源的 TLS 证书普遍缺失/自签/域名不符，逐台修证书不现实；
     * 这里对 HTTPS 放宽校验（自用工具的安全权衡，README 有说明）。
     */
    fun ensureTrustAll() {
        if (trustAllDone) return
        trustAllDone = true
        try {
            val trust = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = arrayOf()
            })
            val sc = SSLContext.getInstance("TLS")
            sc.init(null, trust, SecureRandom())
            HttpsURLConnection.setDefaultSSLSocketFactory(sc.socketFactory)
            HttpsURLConnection.setDefaultHostnameVerifier { _, _ -> true }
        } catch (e: Exception) {
            Log.w(TAG, "ensureTrustAll", e)
        }
    }

    fun httpGetText(urlStr: String): String {
        ensureTrustAll()
        var cur = urlStr
        var hop = 0
        while (hop < 6) {
            hop++
            val conn = URL(cur).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", DEFAULT_UA)
                conn.setRequestProperty("Accept", "*/*")
                conn.connectTimeout = 10000
                conn.readTimeout = 15000
                conn.connect()
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (loc.isNullOrEmpty()) throw IOException("redirect without location")
                    cur = URL(URL(cur), loc).toString()
                } else if (code in 200..299) {
                    val bytes = conn.inputStream.use { it.readBytes() }
                    return decodeSmart(bytes)
                } else {
                    throw IOException("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    /** 优先严格 UTF-8，失败回退 GBK（不少国内源列表是 GBK） */
    fun decodeSmart(bytes: ByteArray): String {
        return try {
            val dec = Charsets.UTF_8.newDecoder()
            dec.onMalformedInput(CodingErrorAction.REPORT)
            dec.onUnmappableCharacter(CodingErrorAction.REPORT)
            dec.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) {
            String(bytes, charset("GBK"))
        }
    }

    /** 拉取源内容（网络 GET 或读本地副本），阻塞调用，放后台线程 */
    fun fetchSourceText(ctx: Context, src: Source): String {
        if (src.url.isNotEmpty()) return httpGetText(src.url)
        val f = File(src.path)
        if (!f.exists()) throw IOException("本地文件不存在")
        return decodeSmart(f.readBytes())
    }

    fun deleteSource(ctx: Context, src: Source) {
        channelsFile(ctx, src.id).delete()
        if (src.path.isNotEmpty()) {
            try {
                val f = File(src.path)
                if (f.parentFile?.absolutePath == playlistDir(ctx).absolutePath) f.delete()
            } catch (e: Exception) {
                Log.w(TAG, "deleteSource file", e)
            }
        }
        if (activeSourceId(ctx) == src.id) setActiveSourceId(ctx, "")
    }

    fun refresh(ctx: Context, src: Source): List<Channel> {
        val text = fetchSourceText(ctx, src)
        val list = PlaylistParser.parse(text)
        if (list.isEmpty()) throw IOException("未解析到频道")
        saveChannels(ctx, src.id, list)
        return list
    }
}
