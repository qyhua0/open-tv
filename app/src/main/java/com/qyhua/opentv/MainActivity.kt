/*
 * 功能描述：主播放界面：播放/换台/换台信息条/退出确认弹窗/黑屏看门狗
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var playerView: PlayerView
    private lateinit var infoBar: View
    private lateinit var tvChannelNumber: TextView
    private lateinit var tvChannelPos: TextView
    private lateinit var tvChannelName: TextView
    private lateinit var tvSourceName: TextView
    private lateinit var numberOverlay: TextView
    private lateinit var centerHint: TextView
    private lateinit var channelPanel: View
    private lateinit var exitDialog: View
    private lateinit var groupList: RecyclerView
    private lateinit var channelList: RecyclerView
    private lateinit var btnFav: Button

    private var player: ExoPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val channelHeaders = HashMap<String, String>()

    private var sources = mutableListOf<Source>()
    private var activeSource: Source? = null
    private var loadedSourceId = ""
    private var openedSourcesOnce = false

    private var allChannels: List<Channel> = emptyList()
    private var groups: List<String> = emptyList()
    private var currentGroup = 1
    private var visible: List<Channel> = emptyList()
    private var current = -1
    private var favs: MutableSet<String> = mutableSetOf()

    private val triedUrls = HashSet<String>()
    private var retryStep = 0

    private val numBuf = StringBuilder()
    private val numCommit = Runnable { commitNumber() }
    private val hintHide = Runnable { centerHint.visibility = View.GONE }
    private val infoHide = Runnable { infoBar.visibility = View.GONE }

    private lateinit var groupAdapter: GroupAdapter
    private lateinit var channelAdapter: ChannelAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        root = findViewById(R.id.root)
        playerView = findViewById(R.id.playerView)
        infoBar = findViewById(R.id.infoBar)
        tvChannelNumber = findViewById(R.id.tvChannelNumber)
        tvChannelPos = findViewById(R.id.tvChannelPos)
        tvChannelName = findViewById(R.id.tvChannelName)
        tvSourceName = findViewById(R.id.tvSourceName)
        numberOverlay = findViewById(R.id.numberOverlay)
        centerHint = findViewById(R.id.centerHint)
        channelPanel = findViewById(R.id.channelPanel)
        exitDialog = findViewById(R.id.exitDialog)
        findViewById<Button>(R.id.btnExitOk).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnExitCancel).setOnClickListener { hideExitDialog() }
        groupList = findViewById(R.id.groupList)
        channelList = findViewById(R.id.channelList)

        groupAdapter = GroupAdapter(emptyList(), selected = { currentGroup }) { idx ->
            val old = currentGroup
            currentGroup = idx
            rebuildVisible()
            channelAdapter.notifyDataSetChanged()
            // 只刷新旧两项，避免全量重绑把焦点 item 回收掉
            groupAdapter.notifyItemChanged(old)
            groupAdapter.notifyItemChanged(idx)
            if (visible.isEmpty()) {
                showHint(if (idx == 0) "还没有收藏：选中频道后按上方「收藏当前」" else "该分组没有频道")
            }
            // 焦点留在分组项上，用户按右键自然进入频道列表
        }
        groupList.layoutManager = LinearLayoutManager(this)
        groupList.adapter = groupAdapter

        channelAdapter = ChannelAdapter(emptyList(),
            favs = { favs },
            currentKey = { visible.getOrNull(current)?.key() ?: "" },
            onPick = { idx -> playChannel(idx, fromPanel = true) })
        channelList.layoutManager = LinearLayoutManager(this)
        channelList.adapter = channelAdapter

        btnFav = findViewById(R.id.btnFav)
        btnFav.setOnClickListener { toggleFav() }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener { refreshCurrent() }
        findViewById<Button>(R.id.btnSources).setOnClickListener {
            startActivity(Intent(this, SourcesActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        ensurePlayer()
        favs = Store.favs(this)
        sources = Store.loadSources(this)
        if (sources.isEmpty()) {
            showHint("还没有播放源：添加网络订阅或导入本地 m3u/txt 文件", sticky = true)
            if (!openedSourcesOnce) {
                openedSourcesOnce = true
                startActivity(Intent(this, SourcesActivity::class.java))
            }
            return
        }
        val want = sources.firstOrNull { it.id == Store.activeSourceId(this) } ?: sources[0]
        Store.setActiveSourceId(this, want.id)
        activeSource = want
        if (want.id != loadedSourceId || SourcesActivity.channelsDirty || allChannels.isEmpty()) {
            loadedSourceId = want.id
            SourcesActivity.channelsDirty = false
            val cached = Store.loadChannels(this, want.id)
            if (cached.isNotEmpty()) setChannels(cached, keepCurrent = false) else refreshCurrent()
        } else {
            channelAdapter.notifyItemRangeChanged(0, channelAdapter.itemCount)
            player?.playWhenReady = true
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        playerView.player = null
        player?.release()
        player = null
    }

    // ---------- 播放器 ----------

    private fun ensurePlayer() {
        if (player != null) return
        Store.ensureTrustAll()
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(DEFAULT_UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8000)
            .setReadTimeoutMs(12000)
        val wrapped = object : DataSource.Factory {
            override fun createDataSource(): DataSource {
                val ds = http.createDataSource()
                if (ds is HttpDataSource) {
                    ds.setRequestProperty("User-Agent", DEFAULT_UA)
                    synchronized(channelHeaders) {
                        for ((k, v) in channelHeaders) ds.setRequestProperty(k, v)
                    }
                }
                return ds
            }
        }
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(wrapped))
            .build()
        p.addListener(playerListener)
        playerView.player = p
        player = p
    }

    // 半死源（m3u8 在但分片不动）不会报错，用超时判定黑屏并自动换台
    private val stallCheck = Runnable {
        val p = player ?: return@Runnable
        if (p.playbackState != Player.STATE_READY && p.playbackState != Player.STATE_ENDED) {
            Log.w(TAG, "stall timeout, treat as play failure")
            handlePlayFailure()
        }
    }

    private fun armStallWatch() {
        mainHandler.removeCallbacks(stallCheck)
        mainHandler.postDelayed(stallCheck, 12000)
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) {
                mainHandler.removeCallbacks(stallCheck)
                hideHint()
                retryStep = 0
                triedUrls.clear()
                // 就地重绑，不回收 holder，保留列表焦点
                channelAdapter.notifyItemRangeChanged(0, channelAdapter.itemCount)
            } else if (state == Player.STATE_BUFFERING) {
                armStallWatch()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "play error: " + error.errorCodeName, error)
            handlePlayFailure()
        }
    }

    private fun playChannel(index: Int, fromPanel: Boolean = false) {
        if (index !in visible.indices) return
        current = index
        triedUrls.clear()
        retryStep = 0
        playExact(visible[index])
        Store.setLastChannelKey(this, visible[index].key())
        if (fromPanel) hidePanel()
    }

    private fun playExact(ch: Channel) {
        synchronized(channelHeaders) {
            channelHeaders.clear()
            channelHeaders.putAll(ch.headers)
        }
        triedUrls.add(ch.url)
        val p = player ?: return
        p.setMediaItem(MediaItem.fromUri(ch.url))
        p.prepare()
        p.playWhenReady = true
        armStallWatch()
        showChannelInfo(ch)
    }

    private fun switchChannel(delta: Int) {
        if (visible.isEmpty()) return
        val idx = ((current + delta) % visible.size + visible.size) % visible.size
        playChannel(idx)
    }

    private fun handlePlayFailure() {
        val ch = visible.getOrNull(current) ?: return
        retryStep++
        val alt = allChannels.firstOrNull { it.name == ch.name && it.url != ch.url && it.url !in triedUrls }
        if (alt != null && retryStep <= 6) {
            showHint("无法播放，尝试备用源 " + retryStep)
            playExact(alt)
            return
        }
        if (retryStep <= 12 && visible.size > 1) {
            showHint(ch.name + " 不可用，自动切到下一个")
            playChannel((current + 1) % visible.size)
            return
        }
        showHint(ch.name + " 所有源均无法播放，可按菜单键换台或刷新源", sticky = true)
    }

    // ---------- 频道列表 ----------

    private fun setChannels(list: List<Channel>, keepCurrent: Boolean) {
        val keepKey = if (keepCurrent) visible.getOrNull(current)?.key() else null
        allChannels = list
        groups = listOf("★收藏", "全部") + list.map { it.group }.distinct()
        if (currentGroup >= groups.size) currentGroup = 1
        groupAdapter.items = groups
        groupAdapter.notifyDataSetChanged()
        rebuildVisible()
        channelAdapter.notifyDataSetChanged()
        if (visible.isEmpty()) {
            showHint("源里没有可用频道", sticky = true)
            return
        }
        val key = keepKey ?: Store.lastChannelKey(this)
        val hadLast = key.isNotEmpty() && visible.any { it.key() == key }
        val idx = visible.indexOfFirst { it.key() == key }.let { if (it >= 0) it else 0 }
        playChannel(idx)
        if (!hadLast) {
            showPanel()
        }
    }

    private fun rebuildVisible() {
        visible = when (currentGroup) {
            0 -> allChannels.filter { favs.contains(it.key()) }
            1 -> allChannels
            else -> allChannels.filter { it.group == groups[currentGroup] }
        }
        channelAdapter.items = visible
        current = -1
    }

    private fun toggleFav() {
        val ch = visible.getOrNull(current) ?: return
        val key = ch.key()
        if (favs.contains(key)) {
            favs.remove(key)
            toast("已取消收藏")
        } else {
            favs.add(key)
            toast("已收藏 " + ch.name)
        }
        Store.setFavs(this, favs)
        if (currentGroup == 0) rebuildVisible()
        if (currentGroup == 0) channelAdapter.notifyDataSetChanged()
        else channelAdapter.notifyItemRangeChanged(0, channelAdapter.itemCount)
        showChannelInfo(ch)
    }

    private fun refreshCurrent() {
        val src = activeSource ?: return
        showHint("正在更新源：" + src.name, sticky = true)
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.refresh(this@MainActivity, src) } }
                .onSuccess { list ->
                    hideHint()
                    toast("已更新 " + list.size + " 个频道")
                    setChannels(list, keepCurrent = true)
                }
                .onFailure { e ->
                    showHint("更新失败：" + (e.message ?: "网络错误"), sticky = allChannels.isEmpty())
                }
        }
    }

    // ---------- 面板 ----------

    private val panelShowing: Boolean get() = channelPanel.visibility == View.VISIBLE

    private fun showPanel() {
        channelPanel.visibility = View.VISIBLE
        groupAdapter.notifyItemRangeChanged(0, groupAdapter.itemCount)
        channelAdapter.notifyItemRangeChanged(0, channelAdapter.itemCount)
        // RV 子项尚未布局时 requestFocus 会失败：先滚动，再多帧重试把焦点放到分组项上
        val g = currentGroup.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
        (groupList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(g, 60)
        focusGroupItem(g, 0)
    }

    private fun focusGroupItem(g: Int, attempt: Int) {
        channelPanel.post {
            if (channelPanel.visibility != View.VISIBLE) return@post
            val child = groupList.layoutManager?.findViewByPosition(g)
            if (child != null && child.requestFocus()) return@post
            if (attempt < 8) focusGroupItem(g, attempt + 1)
            else groupList.requestFocus()
        }
    }

    private fun hidePanel() {
        channelPanel.visibility = View.GONE
        root.requestFocus()
    }

    // ---------- 按键 ----------

    private val exitShowing: Boolean get() = exitDialog.visibility == View.VISIBLE

    private fun showExitDialog() {
        exitDialog.visibility = View.VISIBLE
        findViewById<Button>(R.id.btnExitOk).post {
            findViewById<Button>(R.id.btnExitOk).requestFocus()
        }
    }

    private fun hideExitDialog() {
        exitDialog.visibility = View.GONE
        root.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // 长按重复键吞掉，避免绕过确认弹窗直接退出
            if (event.repeatCount != 0) return true
            if (exitShowing) { hideExitDialog(); return true }
            if (panelShowing) { hidePanel(); return true }
            showExitDialog()
            return true
        }
        if (panelShowing && channelPanel.hasFocus()) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (!panelShowing && visible.isNotEmpty()) {
                switchChannel(-1); return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (!panelShowing && visible.isNotEmpty()) {
                switchChannel(1); return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER ->
                if (!panelShowing) { showPanel(); return true }
            else -> {}
        }
        if (!panelShowing) {
            val d = digitOf(keyCode)
            if (d >= 0) { onDigit(d); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun digitOf(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
        KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
        KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
        KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
        else -> -1
    }

    private fun onDigit(d: Int) {
        if (numBuf.length >= 4) return
        numBuf.append(d)
        numberOverlay.text = numBuf.toString()
        numberOverlay.visibility = View.VISIBLE
        mainHandler.removeCallbacks(numCommit)
        mainHandler.postDelayed(numCommit, 900)
    }

    private fun commitNumber() {
        val n = numBuf.toString().toIntOrNull()
        numBuf.clear()
        numberOverlay.visibility = View.GONE
        if (n == null || n <= 0 || visible.isEmpty()) return
        val byChno = visible.indexOfFirst { it.chno == n }
        val idx = if (byChno >= 0) byChno else n - 1
        if (idx in visible.indices) playChannel(idx) else showHint("没有频道号 " + n)
    }

    // ---------- 提示 ----------

    private fun showChannelInfo(ch: Channel) {
        val star = if (favs.contains(ch.key())) "★ " else ""
        val num = if (ch.chno > 0) ch.chno.toString() else (current + 1).toString()
        tvChannelNumber.text = num
        tvChannelPos.text = if (current in visible.indices) (current + 1).toString() + "/" + visible.size.toString() else ""
        tvChannelName.text = star + ch.name
        btnFav.text = if (favs.contains(ch.key())) "已收藏·取消" else "收藏当前"
        tvSourceName.text = (activeSource?.name ?: "") + " · " + ch.group
        infoBar.visibility = View.VISIBLE
        mainHandler.removeCallbacks(infoHide)
        mainHandler.postDelayed(infoHide, 5000)
    }

    private fun showHint(text: String, sticky: Boolean = false) {
        centerHint.text = text
        centerHint.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hintHide)
        if (!sticky) mainHandler.postDelayed(hintHide, 3000)
    }

    private fun hideHint() {
        mainHandler.removeCallbacks(hintHide)
        centerHint.visibility = View.GONE
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
