/*
 * 功能描述：订阅源管理界面：添加/刷新/删除/本地导入
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class SourcesActivity : AppCompatActivity() {

    companion object {
        @Volatile
        var channelsDirty = false
    }

    private val sources = mutableListOf<Source>()
    private lateinit var adapter: SourceAdapter
    private lateinit var etName: EditText
    private lateinit var etUrl: EditText

    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importLocal(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sources)

        sources.clear()
        sources.addAll(Store.loadSources(this))

        etName = findViewById(R.id.etName)
        etUrl = findViewById(R.id.etUrl)

        adapter = SourceAdapter(
            items = sources,
            activeId = { Store.activeSourceId(this) },
            onUse = { idx ->
                sources.getOrNull(idx)?.let {
                    Store.setActiveSourceId(this, it.id)
                    channelsDirty = true
                    toast("已切换：" + it.name)
                    adapter.notifyDataSetChanged()
                }
            },
            onReload = { idx ->
                val src = sources.getOrNull(idx) ?: return@SourceAdapter
                lifecycleScope.launch {
                    runCatching { withContext(Dispatchers.IO) { Store.refresh(this@SourcesActivity, src) } }
                        .onSuccess {
                            channelsDirty = true
                            toast("已更新 " + it.size + " 个频道")
                        }
                        .onFailure { e -> toast("更新失败：" + (e.message ?: "网络错误")) }
                }
            },
            onDel = { idx ->
                val src = sources.getOrNull(idx) ?: return@SourceAdapter
                Store.deleteSource(this, src)
                sources.removeAt(idx)
                Store.saveSources(this, sources)
                channelsDirty = true
                adapter.notifyDataSetChanged()
                toast("已删除：" + src.name)
            }
        )
        val rv = findViewById<RecyclerView>(R.id.sourceList)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        if (sources.isEmpty()) etUrl.requestFocus()

        findViewById<Button>(R.id.btnAdd).setOnClickListener { addRemote() }
        findViewById<Button>(R.id.btnImport).setOnClickListener { openDoc.launch(arrayOf("*/*")) }
        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }
    }

    override fun onPause() {
        super.onPause()
        Store.saveSources(this, sources)
    }

    private fun addRemote() {
        val url = etUrl.text.toString().trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            toast("请输入 http(s) 订阅地址")
            return
        }
        val name = etName.text.toString().trim()
            .ifEmpty { try { Uri.parse(url).host ?: "" } catch (e: Exception) { "" } }
            .ifEmpty { "网络源" + (sources.size + 1) }
        val src = Source("R" + System.currentTimeMillis(), name, url, "")
        sources.add(src)
        Store.saveSources(this, sources)
        etUrl.text.clear()
        etName.text.clear()
        Store.setActiveSourceId(this, src.id)
        adapter.notifyDataSetChanged()
        lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO) { Store.refresh(this@SourcesActivity, src) } }
                .onSuccess {
                    channelsDirty = true
                    toast("已添加并启用：" + name + "（" + it.size + " 频道）")
                }
                .onFailure { e ->
                    toast("源已添加，但首次拉取失败：" + (e.message ?: "网络错误") + "（可在列表里刷新）")
                }
        }
    }

    private fun importLocal(uri: Uri) {
        val displayName = queryName(uri)
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IOException("无法读取文件")
                    val text = Store.decodeSmart(bytes)
                    val channels = PlaylistParser.parse(text)
                    if (channels.isEmpty()) throw IOException("未解析到频道（支持 m3u / txt）")
                    val id = "L" + System.currentTimeMillis()
                    val f = File(Store.playlistDir(this@SourcesActivity), id + ".m3u")
                    f.writeBytes(bytes)
                    Triple(id, f.absolutePath, channels)
                }
            }
            result.onSuccess { (id, path, channels) ->
                val src = Source(id, displayName, "", path)
                sources.add(src)
                Store.saveSources(this@SourcesActivity, sources)
                Store.saveChannels(this@SourcesActivity, id, channels)
                Store.setActiveSourceId(this@SourcesActivity, id)
                channelsDirty = true
                adapter.notifyDataSetChanged()
                toast("已导入 " + channels.size + " 个频道：" + displayName)
            }.onFailure { e ->
                toast("导入失败：" + (e.message ?: "格式不支持"))
            }
        }
    }

    private fun queryName(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: ""
            }
        } catch (e: Exception) { /* ignore */ }
        if (name.isEmpty()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "本地源"
        return name
    }

    private fun toast(text: String) =
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

class SourceAdapter(
    val items: List<Source>,
    val activeId: () -> String,
    val onUse: (Int) -> Unit,
    val onReload: (Int) -> Unit,
    val onDel: (Int) -> Unit
) : RecyclerView.Adapter<SourceAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.srcName)
        val url: TextView = v.findViewById(R.id.srcUrl)
        val btnUse: Button = v.findViewById(R.id.btnUse)
        val btnReload: Button = v.findViewById(R.id.btnReload)
        val btnDel: Button = v.findViewById(R.id.btnDel)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_source, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val s = items[position]
        val active = s.id == activeId()
        holder.name.text = s.name + if (active) "（使用中）" else ""
        holder.url.text = if (s.url.isNotEmpty()) s.url else "本地文件：" + File(s.path).name
        holder.btnUse.isEnabled = !active
        holder.btnUse.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onUse(p)
        }
        holder.btnReload.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onReload(p)
        }
        holder.btnDel.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onDel(p)
        }
    }
}
