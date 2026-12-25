package com.luckyme258.zflyhub.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.luckyme258.zflyhub.R

/** 一行列表数据：标题 + 副标题 + 右侧小标签，和桌面端 rowItem 的信息分层一致 */
data class Row(val title: String, val sub: String = "", val tag: String = "")

class RowAdapter(
    private val onClick: (Int) -> Unit,
    private val onLongClick: ((Int) -> Unit)? = null,
) :
    RecyclerView.Adapter<RowAdapter.VH>() {

    private val items = ArrayList<Row>()

    fun submit(list: List<Row>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun append(list: List<Row>) {
        val from = items.size
        items.addAll(list)
        notifyItemRangeInserted(from, list.size)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_row, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = items[position]
        holder.title.text = r.title
        holder.sub.text = r.sub
        holder.sub.visibility = if (r.sub.isEmpty()) View.GONE else View.VISIBLE
        holder.tag.text = r.tag
        holder.tag.visibility = if (r.tag.isEmpty()) View.GONE else View.VISIBLE
        holder.itemView.setOnClickListener { onClick(position) }
        holder.itemView.setOnLongClickListener {
            val h = onLongClick ?: return@setOnLongClickListener false
            h(position)
            true
        }
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.title)
        val sub: TextView = v.findViewById(R.id.sub)
        val tag: TextView = v.findViewById(R.id.tag)
    }
}
