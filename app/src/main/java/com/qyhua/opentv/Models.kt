/*
 * 功能描述：频道、分组、订阅等数据模型
 * 作者：zhenhua
 * 日期：2026-11-22
 */
package com.qyhua.opentv

/** 一个频道条目（一个 url 一条；同名多条即多源回退候选） */
data class Channel(
    val name: String,
    val url: String,
    val group: String,
    val logo: String,
    val chno: Int,
    val headers: Map<String, String>
) {
    fun key(): String = group + "|" + name
}

/** 播放源：url 非空=网络订阅；path 非空=本地导入副本 */
data class Source(
    val id: String,
    val name: String,
    val url: String,
    val path: String
)
