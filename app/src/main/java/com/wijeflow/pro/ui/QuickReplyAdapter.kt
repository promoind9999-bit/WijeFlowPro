package com.wijeflow.pro.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.wijeflow.pro.R
import com.wijeflow.pro.data.QuickReply
import com.wijeflow.pro.databinding.ItemQuickReplyBinding

class QuickReplyAdapter(
    private val onPin: (QuickReply) -> Unit,
    private val onCopy: (QuickReply) -> Unit,
    private val onEdit: (QuickReply) -> Unit,
    private val onDelete: (QuickReply) -> Unit
) : RecyclerView.Adapter<QuickReplyAdapter.VH>() {

    private var items: List<QuickReply> = emptyList()

    fun submitList(newItems: List<QuickReply>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemQuickReplyBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context
        with(holder.binding) {
            tvTitle.text = item.title
            tvBody.text = item.body
            tvCategory.text = item.category
            tvUsage.text = if (item.useCount > 0) "Used ${item.useCount} times" else "Ready to send"

            val pinTint = if (item.isPinned) {
                ContextCompat.getColor(ctx, R.color.wf_emerald)
            } else {
                ContextCompat.getColor(ctx, R.color.wf_text_muted)
            }
            btnPin.setColorFilter(pinTint)

            btnPin.setOnClickListener { onPin(item) }
            btnCopy.setOnClickListener { onCopy(item) }
            btnEdit.setOnClickListener { onEdit(item) }
            btnDelete.setOnClickListener { onDelete(item) }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val binding: ItemQuickReplyBinding) : RecyclerView.ViewHolder(binding.root)
}
