package com.wijeflow.pro.data

data class QuickReply(
    val id: Long = 0,
    val title: String,
    val body: String,
    val category: String = "General",
    val isPinned: Boolean = false,
    val useCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)
