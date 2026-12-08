/*
 * 功能描述：分组、频道、订阅列表的 RecyclerView 适配器
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class GroupAdapter(
    var items: List<String>,
    val selected: () -> Int,
    val onPick: (Int) -> Unit
) : RecyclerView.Adapter<GroupAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tv: TextView = v.findViewById(R.id.groupName)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_group, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val sel = position == selected()
        holder.tv.text = if (sel) {
            android.text.SpannableString("▍ " + items[position]).apply {
                setSpan(android.text.style.ForegroundColorSpan(0xAAFFFFFF.toInt()), 0, 1,
                    android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length,
                    android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else items[position]
        holder.itemView.isSelected = sel
        holder.itemView.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onPick(p)
        }
    }
}

class ChannelAdapter(
    var items: List<Channel>,
    val favs: () -> Set<String>,
    val currentKey: () -> String,
    val onPick: (Int) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.itemName)
        val sub: TextView = v.findViewById(R.id.itemSub)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val c = items[position]
        val pre = StringBuilder()
        if (c.key() == currentKey()) pre.append("▶ ")
        if (favs().contains(c.key())) pre.append("★")
        holder.name.text = if (pre.isEmpty()) c.name else android.text.SpannableString(pre.toString() + c.name).apply {
            if (pre.startsWith("▶")) setSpan(android.text.style.ForegroundColorSpan(0xFF22D3EE.toInt()), 0, 2,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            val starAt = pre.indexOf('★')
            if (starAt >= 0) setSpan(android.text.style.ForegroundColorSpan(0xFFFFC107.toInt()), starAt, starAt + 1,
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        holder.sub.text = c.group
        holder.itemView.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) onPick(p)
        }
    }
}
