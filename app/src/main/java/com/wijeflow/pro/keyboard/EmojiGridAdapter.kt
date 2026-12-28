package com.wijeflow.pro.keyboard

import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class EmojiGridAdapter(
    private val onEmojiClick: (String) -> Unit
) : RecyclerView.Adapter<EmojiGridAdapter.VH>() {

    private var emojis: List<String> = emptyList()
    private var cellHeightPx: Int = 120

    init {
        setHasStableIds(true)
    }

    fun submit(items: List<String>, cellHeight: Int) {
        if (emojis === items && cellHeightPx == cellHeight) return
        emojis = items
        cellHeightPx = cellHeight
        notifyDataSetChanged()
    }

    override fun getItemId(position: Int): Long {
        return emojis[position].hashCode().toLong() and 0xFFFFFFFFL
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val tv = TextView(parent.context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                cellHeightPx
            )
        }
        return VH(tv)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val emoji = emojis[position]
        if (holder.tv.layoutParams.height != cellHeightPx) {
            holder.tv.layoutParams.height = cellHeightPx
        }
        holder.tv.text = emoji
        holder.tv.setOnClickListener { onEmojiClick(emoji) }
    }

    override fun getItemCount(): Int = emojis.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}
