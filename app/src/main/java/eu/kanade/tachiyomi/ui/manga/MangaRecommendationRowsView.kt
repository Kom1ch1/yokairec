package eu.kanade.tachiyomi.ui.manga

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.database.models.create
import eu.kanade.tachiyomi.databinding.SourceGlobalSearchControllerCardItemBinding
import eu.kanade.tachiyomi.domain.manga.models.Manga
import eu.kanade.tachiyomi.source.model.SManga
import yokai.domain.manga.models.cover
import yokai.presentation.core.util.coil.loadManga

class MangaRecommendationRowsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    private val creatorRow: View
    private val similarRow: View
    private val creatorAdapter = RecommendationCardAdapter()
    private val similarAdapter = RecommendationCardAdapter()

    var callbacks: Callbacks? = null
        set(value) {
            field = value
            creatorAdapter.callbacks = value
            similarAdapter.callbacks = value
        }

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.manga_recommendation_rows, this, true)
        creatorRow = findViewById(R.id.creator_recommendation_row)
        similarRow = findViewById(R.id.similar_recommendation_row)
        findViewById<RecyclerView>(R.id.creator_recommendation_list).apply {
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            adapter = creatorAdapter
            itemAnimator = null
        }
        findViewById<RecyclerView>(R.id.similar_recommendation_list).apply {
            layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
            adapter = similarAdapter
            itemAnimator = null
        }
        isVisible = false
    }

    fun bind(
        sourceId: Long,
        creatorWorks: List<SManga>,
        similarManga: List<SManga>,
        favoriteUrls: Set<String>,
    ) {
        creatorAdapter.submit(sourceId, creatorWorks, favoriteUrls)
        similarAdapter.submit(sourceId, similarManga, favoriteUrls)
        creatorRow.isVisible = creatorWorks.isNotEmpty()
        similarRow.isVisible = similarManga.isNotEmpty()
        isVisible = creatorWorks.isNotEmpty() || similarManga.isNotEmpty()
    }

    fun markFavorite(url: String) {
        creatorAdapter.markFavorite(url)
        similarAdapter.markFavorite(url)
    }

    interface Callbacks {
        fun onRecommendationClick(manga: SManga)
        fun onRecommendationLongClick(manga: SManga, onAdded: () -> Unit)
    }

    private class RecommendationCardAdapter : RecyclerView.Adapter<CardHolder>() {
        private var sourceId = 0L
        private var items = emptyList<SManga>()
        private var favoriteUrls = emptySet<String>()
        var callbacks: Callbacks? = null

        init {
            setHasStableIds(true)
        }

        fun submit(sourceId: Long, next: List<SManga>, favorites: Set<String>) {
            val previous = items
            this.sourceId = sourceId
            items = next
            favoriteUrls = favorites
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = previous.size
                override fun getNewListSize() = next.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    previous[oldItemPosition].url == next[newItemPosition].url
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
                    previous[oldItemPosition].title == next[newItemPosition].title &&
                        previous[oldItemPosition].thumbnail_url == next[newItemPosition].thumbnail_url &&
                        (previous[oldItemPosition].url in favorites) == (next[newItemPosition].url in favorites)
            }).dispatchUpdatesTo(this)
        }

        fun markFavorite(url: String) {
            favoriteUrls = favoriteUrls + url
            val index = items.indexOfFirst { it.url == url }
            if (index >= 0) notifyItemChanged(index)
        }

        override fun getItemId(position: Int): Long = 31L * sourceId + items[position].url.hashCode()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
            val binding = SourceGlobalSearchControllerCardItemBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return CardHolder(binding)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: CardHolder, position: Int) {
            val item = items[position]
            holder.bind(sourceId, item, item.url in favoriteUrls)
            holder.itemView.setOnClickListener { callbacks?.onRecommendationClick(item) }
            holder.itemView.setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                callbacks?.onRecommendationLongClick(item) { markFavorite(item.url) }
                true
            }
        }
    }

    private class CardHolder(
        private val binding: SourceGlobalSearchControllerCardItemBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(sourceId: Long, item: SManga, favorite: Boolean) {
            binding.title.text = item.title
            binding.favoriteButton.isVisible = favorite
            binding.itemImage.dispose()
            binding.itemImage.setImageDrawable(null)
            if (!item.thumbnail_url.isNullOrBlank()) {
                val coverManga = Manga.create(item.url, item.title, sourceId).apply {
                    copyFrom(item)
                }
                binding.itemImage.loadManga(coverManga.cover(), binding.progress)
            }
        }
    }
}
