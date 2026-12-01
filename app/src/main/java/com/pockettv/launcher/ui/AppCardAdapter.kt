package com.pockettv.launcher.ui

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.pockettv.launcher.R
import com.pockettv.launcher.databinding.ItemStreamingCardBinding
import com.pockettv.launcher.model.StreamingApp

class AppCardAdapter(
    private val onAppClick: (StreamingApp) -> Unit,
    private val onAppFocused: (StreamingApp) -> Unit
) : RecyclerView.Adapter<AppCardAdapter.AppViewHolder>() {

    private val items = mutableListOf<StreamingApp>()

    fun submitList(newItems: List<StreamingApp>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppViewHolder {
        val binding = ItemStreamingCardBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return AppViewHolder(binding)
    }

    override fun onBindViewHolder(holder: AppViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class AppViewHolder(
        private val binding: ItemStreamingCardBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(app: StreamingApp) {
            val ctx = binding.root.context
            binding.tvAppName.text = app.name

            val gradient = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(app.colorStart, app.colorEnd)
            ).apply {
                cornerRadius = 14f * ctx.resources.displayMetrics.density
            }
            binding.cardContent.background = gradient

            if (app.icon != null) {
                binding.ivAppIcon.visibility = View.VISIBLE
                binding.ivAppIcon.setImageDrawable(app.icon)
                binding.tvMonogram.visibility = View.GONE
            } else {
                binding.ivAppIcon.visibility = View.GONE
                binding.tvMonogram.visibility = View.VISIBLE
                binding.tvMonogram.text = app.monogram
            }

            if (app.isCurated) {
                binding.tvBadge.visibility = View.VISIBLE
                binding.tvBadge.text = if (app.isInstalled) {
                    ctx.getString(R.string.status_installed)
                } else {
                    ctx.getString(R.string.status_not_installed)
                }
                binding.tvBadge.alpha = if (app.isInstalled) 0.95f else 0.7f
            } else {
                binding.tvBadge.visibility = View.GONE
            }

            binding.cardFocusWrapper.alpha = if (app.isInstalled) 1.0f else 0.85f

            binding.cardFocusWrapper.setOnClickListener {
                onAppClick(app)
            }

            binding.cardFocusWrapper.setOnFocusChangeListener { view, hasFocus ->
                val scale = if (hasFocus) 1.06f else 1.0f
                view.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(140)
                    .start()
                view.z = if (hasFocus) 12f else 0f
                if (hasFocus) {
                    onAppFocused(app)
                }
            }
        }
    }
}
