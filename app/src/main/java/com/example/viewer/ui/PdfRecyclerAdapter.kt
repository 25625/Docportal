package com.example.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Renders PDF pages natively via Android PdfRenderer inside a scrollable RecyclerView.
 * Strictly non-interactive for export (no long-press, no saving, no external apps).
 */
class PdfRecyclerAdapter private constructor(
    private val context: Context,
    private val parcelFd: ParcelFileDescriptor,
    private val pdfRenderer: PdfRenderer,
    private val isDarkTheme: Boolean
) : RecyclerView.Adapter<PdfRecyclerAdapter.PdfPageViewHolder>() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val renderLock = Any()

    private val pageCache = object : LruCache<Int, Bitmap>(6) {
        override fun entryRemoved(
            evicted: Boolean,
            key: Int,
            oldValue: Bitmap,
            newValue: Bitmap?
        ) {
            // Let GC reclaim evicted bitmaps safely without risking draw-time recycled crashes
        }
    }

    @Volatile
    private var isClosed = false

    val pageCount: Int
        get() = synchronized(renderLock) {
            if (isClosed) 0 else try {
                pdfRenderer.pageCount
            } catch (_: Exception) {
                0
            }
        }

    override fun getItemCount(): Int = pageCount

    companion object {
        fun createSafely(
            context: Context,
            pdfFile: File,
            isDarkTheme: Boolean
        ): Result<PdfRecyclerAdapter> {
            var fd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            return try {
                if (!pdfFile.exists() || pdfFile.length() == 0L) {
                    throw IOException("PDF file is missing or empty.")
                }
                fd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(fd)
                if (renderer.pageCount <= 0) {
                    throw IOException("PDF document contains no displayable pages.")
                }
                Result.success(
                    PdfRecyclerAdapter(
                        context = context,
                        parcelFd = fd,
                        pdfRenderer = renderer,
                        isDarkTheme = isDarkTheme
                    )
                )
            } catch (e: Exception) {
                try {
                    renderer?.close()
                } catch (_: Exception) {
                }
                try {
                    fd?.close()
                } catch (_: Exception) {
                }
                Result.failure(e)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PdfPageViewHolder {
        val density = parent.resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()
        val cardRadius = 12 * density

        val container = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(padH, padV, padH, padV)
            }
            background = GradientDrawable().apply {
                cornerRadius = cardRadius
                setColor(if (isDarkTheme) Color.parseColor("#1E293B") else Color.WHITE)
                setStroke((1 * density).toInt(), if (isDarkTheme) Color.parseColor("#334155") else Color.parseColor("#D5DFEA"))
            }
            clipToOutline = true
            isLongClickable = false
            setOnLongClickListener { true }
        }

        val imageView = ImageView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            isLongClickable = false
            setOnLongClickListener { true }
        }

        val pageLabel = TextView(parent.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            gravity = Gravity.CENTER
            textSize = 12f
            setPadding(padH, (8 * density).toInt(), padH, (8 * density).toInt())
            setTextColor(if (isDarkTheme) Color.parseColor("#94A3B8") else Color.parseColor("#52637A"))
            setTextIsSelectable(false)
            isLongClickable = false
            setOnLongClickListener { true }
        }

        container.addView(imageView)
        container.addView(pageLabel)
        return PdfPageViewHolder(container, imageView, pageLabel)
    }

    override fun onBindViewHolder(holder: PdfPageViewHolder, position: Int) {
        holder.renderJob?.cancel()
        holder.pageLabel.text = "Page ${position + 1} of $pageCount"
        holder.imageView.contentDescription = "PDF page ${position + 1} of $pageCount"

        val cached = pageCache.get(position)
        if (cached != null && !cached.isRecycled) {
            holder.imageView.setImageBitmap(cached)
            return
        }

        holder.imageView.setImageDrawable(null)
        val targetWidth = context.resources.displayMetrics.widthPixels.coerceIn(720, 1800)

        holder.renderJob = scope.launch {
            val rendered = withContext(Dispatchers.IO) {
                renderPageBitmap(position, targetWidth)
            }
            if (rendered != null && !isClosed && holder.bindingAdapterPosition == position) {
                pageCache.put(position, rendered)
                holder.imageView.setImageBitmap(rendered)
            }
        }
    }

    override fun onViewRecycled(holder: PdfPageViewHolder) {
        holder.renderJob?.cancel()
        holder.renderJob = null
        super.onViewRecycled(holder)
    }

    private fun renderPageBitmap(index: Int, targetWidth: Int): Bitmap? {
        synchronized(renderLock) {
            if (isClosed || index < 0 || index >= pdfRenderer.pageCount) return null
            return try {
                pdfRenderer.openPage(index).use { page ->
                    val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                    val bmpWidth = targetWidth
                    val bmpHeight = (page.height * scale).toInt().coerceIn(200, 3200)
                    val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun close() {
        synchronized(renderLock) {
            if (isClosed) return
            isClosed = true
            scope.cancel()
            pageCache.evictAll()
            try {
                pdfRenderer.close()
            } catch (_: Exception) {
            }
            try {
                parcelFd.close()
            } catch (_: Exception) {
            }
        }
    }

    class PdfPageViewHolder(
        val root: LinearLayout,
        val imageView: ImageView,
        val pageLabel: TextView
    ) : RecyclerView.ViewHolder(root) {
        var renderJob: Job? = null
    }
}
