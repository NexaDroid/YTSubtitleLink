package com.ytsub.downloader

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.ytsub.downloader.databinding.ItemHistoryBinding
import com.ytsub.downloader.model.HistoryItem

class HistoryAdapter(
    private val onClick: (HistoryItem) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder>() {

    private val items = ArrayList<HistoryItem>()

    fun submit(newItems: List<HistoryItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val binding = ItemHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return HistoryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class HistoryViewHolder(
        private val binding: ItemHistoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: HistoryItem) {
            binding.historyTitleText.text = item.title
            binding.historySubtitleText.text = buildString {
                if (item.author.isNotBlank()) {
                    append(item.author)
                    append(" • ")
                }
                append(item.videoId)
            }
            binding.historyCountText.text = "${item.trackCount} sub"
            binding.root.setOnClickListener { onClick(item) }
        }
    }
}
