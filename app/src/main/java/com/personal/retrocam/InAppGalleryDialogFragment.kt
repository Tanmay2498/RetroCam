package com.personal.retrocam

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

data class RetroMediaItem(
    val uri: Uri,
    val displayName: String,
    val dateAddedSec: Long,
    val isVideo: Boolean
)

class InAppGalleryDialogFragment :
    DialogFragment(),
    PhotoEditorDialogFragment.OnPhotoSavedListener {

    interface OnGalleryChangedListener {
        fun onGalleryChanged()
    }

    private lateinit var mediaCanvas: FrameLayout
    private lateinit var galleryTopBar: View
    private lateinit var galleryBottomChrome: View
    private lateinit var txtCounter: TextView
    private lateinit var txtMeta: TextView
    private lateinit var txtMediaTypeBadge: TextView
    private lateinit var btnEdit: MaterialButton
    private lateinit var btnPickToEdit: MaterialButton
    private lateinit var btnInfo: MaterialButton
    private lateinit var dividerBeforeDelete: View
    private lateinit var btnDelete: MaterialButton
    private lateinit var imgFullMedia: ImageView
    private lateinit var videoFullMedia: VideoView
    private lateinit var txtEmpty: TextView
    private lateinit var filmstripContainer: LinearLayout

    private lateinit var infoOverlay: View
    private lateinit var txtInfoDetails: TextView
    private lateinit var deleteConfirmOverlay: View
    private lateinit var txtDeleteFileName: TextView

    private val mediaItems = mutableListOf<RetroMediaItem>()
    private val thumbCards = mutableListOf<MaterialCardView>()
    private var currentIndex = 0
    private var chromeVisible = true
    private var ioExecutor: ExecutorService? = null

    private val pickExternalPhotoLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                openEditor(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        ioExecutor = Executors.newFixedThreadPool(2)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).apply {
            window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.dialog_in_app_gallery, container, false)
        mediaCanvas = root.findViewById(R.id.mediaCanvas)
        galleryTopBar = root.findViewById(R.id.galleryTopBar)
        galleryBottomChrome = root.findViewById(R.id.galleryBottomChrome)
        txtCounter = root.findViewById(R.id.txtGalleryCounter)
        txtMeta = root.findViewById(R.id.txtGalleryMeta)
        txtMediaTypeBadge = root.findViewById(R.id.txtMediaTypeBadge)
        btnEdit = root.findViewById(R.id.btnEditMedia)
        btnPickToEdit = root.findViewById(R.id.btnPickToEdit)
        btnInfo = root.findViewById(R.id.btnInfoMedia)
        dividerBeforeDelete = root.findViewById(R.id.dividerBeforeDelete)
        btnDelete = root.findViewById(R.id.btnDeleteMedia)
        imgFullMedia = root.findViewById(R.id.imgFullMedia)
        videoFullMedia = root.findViewById(R.id.videoFullMedia)
        txtEmpty = root.findViewById(R.id.txtEmptyGallery)
        filmstripContainer = root.findViewById(R.id.filmstripContainer)

        infoOverlay = root.findViewById(R.id.infoOverlay)
        txtInfoDetails = root.findViewById(R.id.txtInfoDetails)
        deleteConfirmOverlay = root.findViewById(R.id.deleteConfirmOverlay)
        txtDeleteFileName = root.findViewById(R.id.txtDeleteFileName)

        root.findViewById<MaterialButton>(R.id.btnCloseGallery).setOnClickListener {
            dismiss()
        }

        btnEdit.setOnClickListener {
            val item = mediaItems.getOrNull(currentIndex) ?: return@setOnClickListener
            if (!item.isVideo) {
                openEditor(item.uri)
            }
        }

        btnPickToEdit.setOnClickListener {
            pickExternalPhotoLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        btnInfo.setOnClickListener {
            showInfoSheet()
        }

        root.findViewById<MaterialButton>(R.id.btnCloseInfo).setOnClickListener {
            infoOverlay.visibility = View.GONE
        }
        infoOverlay.setOnClickListener {
            infoOverlay.visibility = View.GONE
        }

        btnDelete.setOnClickListener {
            val item = mediaItems.getOrNull(currentIndex) ?: return@setOnClickListener
            txtDeleteFileName.text = item.displayName
            deleteConfirmOverlay.visibility = View.VISIBLE
        }

        root.findViewById<MaterialButton>(R.id.btnCancelDelete).setOnClickListener {
            deleteConfirmOverlay.visibility = View.GONE
        }
        deleteConfirmOverlay.setOnClickListener {
            deleteConfirmOverlay.visibility = View.GONE
        }

        root.findViewById<MaterialButton>(R.id.btnConfirmDelete).setOnClickListener {
            deleteConfirmOverlay.visibility = View.GONE
            deleteCurrentItem()
        }

        // Swipe left/right to navigate + tap to hide/show Nothing OS chrome
        val gestureDetector = GestureDetector(
            requireContext(),
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (mediaItems.isNotEmpty()) {
                        toggleChrome()
                    }
                    return true
                }

                override fun onFling(
                    e1: MotionEvent?,
                    e2: MotionEvent,
                    velocityX: Float,
                    velocityY: Float
                ): Boolean {
                    if (e1 == null || mediaItems.size <= 1) return false
                    val dx = e2.x - e1.x
                    val dy = e2.y - e1.y
                    if (abs(dx) > abs(dy) && abs(dx) > 90 && abs(velocityX) > 200) {
                        if (dx < 0 && currentIndex < mediaItems.lastIndex) {
                            currentIndex++
                            showCurrentItem()
                            return true
                        } else if (dx > 0 && currentIndex > 0) {
                            currentIndex--
                            showCurrentItem()
                            return true
                        }
                    }
                    return false
                }
            }
        )

        mediaCanvas.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }

        videoFullMedia.setOnPreparedListener { mp ->
            mp.isLooping = true
            videoFullMedia.start()
        }

        loadMedia()
        return root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        videoFullMedia.stopPlayback()
    }

    override fun onDestroy() {
        super.onDestroy()
        ioExecutor?.shutdownNow()
        ioExecutor = null
    }

    override fun onPhotoSaved(savedUri: Uri) {
        currentIndex = 0
        loadMedia()
        (activity as? OnGalleryChangedListener)?.onGalleryChanged()
    }

    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        val targetAlpha = if (chromeVisible) 1f else 0f
        if (chromeVisible) {
            galleryTopBar.visibility = View.VISIBLE
            galleryBottomChrome.visibility = View.VISIBLE
        }
        galleryTopBar.animate()
            .alpha(targetAlpha)
            .setDuration(160)
            .withEndAction {
                if (!chromeVisible) galleryTopBar.visibility = View.GONE
            }
            .start()

        galleryBottomChrome.animate()
            .alpha(targetAlpha)
            .setDuration(160)
            .withEndAction {
                if (!chromeVisible) galleryBottomChrome.visibility = View.GONE
            }
            .start()
    }

    private fun openEditor(uri: Uri) {
        if (childFragmentManager.findFragmentByTag(PhotoEditorDialogFragment.TAG) == null) {
            videoFullMedia.stopPlayback()
            PhotoEditorDialogFragment.newInstance(uri)
                .show(childFragmentManager, PhotoEditorDialogFragment.TAG)
        }
    }

    private fun showInfoSheet() {
        val item = mediaItems.getOrNull(currentIndex) ?: return
        val dateStr = SimpleDateFormat("dd MMM yyyy, HH:mm:ss", Locale.US)
            .format(Date(item.dateAddedSec * 1000L))
        val typeStr = if (item.isVideo) "VIDEO" else "PHOTO"

        txtInfoDetails.text = "NAME: ${item.displayName}\nTYPE: $typeStr\nDATE: $dateStr\nRES:  Loading..."
        infoOverlay.visibility = View.VISIBLE

        val appContext = requireContext().applicationContext
        ioExecutor?.execute {
            val resStr = readMediaDimensions(appContext, item)
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                txtInfoDetails.text =
                    "NAME: ${item.displayName}\nTYPE: $typeStr\nDATE: $dateStr\nRES:  $resStr"
            }
        }
    }

    private fun readMediaDimensions(context: Context, item: RetroMediaItem): String {
        return try {
            if (item.isVideo) {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(context, item.uri)
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                retriever.release()
                if (w != null && h != null) "${w} × ${h}" else "Unknown"
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    "${opts.outWidth} × ${opts.outHeight}"
                } else {
                    "Unknown"
                }
            }
        } catch (_: Exception) {
            "Unknown"
        }
    }

    private fun loadMedia() {
        val appContext = requireContext().applicationContext
        ioExecutor?.execute {
            val loaded = queryRetroMedia(appContext)
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                mediaItems.clear()
                mediaItems.addAll(loaded)
                if (currentIndex >= mediaItems.size) {
                    currentIndex = (mediaItems.size - 1).coerceAtLeast(0)
                }
                buildFilmstrip()
                showCurrentItem()
            }
        }
    }

    private fun buildFilmstrip() {
        filmstripContainer.removeAllViews()
        thumbCards.clear()
        val ctx = requireContext()
        val sizePx = dpToPx(52)
        val marginPx = dpToPx(6)

        mediaItems.forEachIndexed { index, item ->
            val card = MaterialCardView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginPx
                }
                radius = dpToPx(8).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(Color.parseColor("#111111"))
                strokeWidth = dpToPx(1)
                strokeColor = Color.parseColor("#262626")
                setOnClickListener {
                    currentIndex = index
                    showCurrentItem()
                }
            }

            val frame = FrameLayout(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }

            val img = ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            frame.addView(img)

            if (item.isVideo) {
                val badge = TextView(ctx).apply {
                    text = "▶"
                    textSize = 9f
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.parseColor("#AA000000"))
                    setPadding(dpToPx(3), dpToPx(1), dpToPx(3), dpToPx(1))
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM or Gravity.END
                    )
                }
                frame.addView(badge)
            }

            card.addView(frame)
            filmstripContainer.addView(card)
            thumbCards.add(card)

            val appContext = ctx.applicationContext
            ioExecutor?.execute {
                val thumb = loadThumbnail(appContext, item, 160)
                activity?.runOnUiThread {
                    if (isAdded && thumb != null) {
                        img.setImageBitmap(thumb)
                    }
                }
            }
        }
    }

    private fun showCurrentItem() {
        videoFullMedia.stopPlayback()

        if (mediaItems.isEmpty()) {
            txtCounter.text = "0 / 0"
            txtMeta.text = ""
            txtMediaTypeBadge.visibility = View.GONE
            btnEdit.visibility = View.GONE
            btnInfo.visibility = View.GONE
            dividerBeforeDelete.visibility = View.GONE
            btnDelete.visibility = View.GONE
            imgFullMedia.visibility = View.GONE
            videoFullMedia.visibility = View.GONE
            txtEmpty.visibility = View.VISIBLE
            return
        }

        txtEmpty.visibility = View.GONE
        btnInfo.visibility = View.VISIBLE
        dividerBeforeDelete.visibility = View.VISIBLE
        btnDelete.visibility = View.VISIBLE
        txtMediaTypeBadge.visibility = View.VISIBLE

        val item = mediaItems[currentIndex]
        btnEdit.visibility = if (item.isVideo) View.GONE else View.VISIBLE
        txtMediaTypeBadge.text = if (item.isVideo) "● VIDEO" else "● PHOTO"

        txtCounter.text = "${currentIndex + 1} / ${mediaItems.size}"
        val dateStr = SimpleDateFormat("dd MMM, HH:mm", Locale.US)
            .format(Date(item.dateAddedSec * 1000L))
        txtMeta.text = dateStr

        thumbCards.forEachIndexed { idx, card ->
            if (idx == currentIndex) {
                card.strokeColor = Color.WHITE
                card.strokeWidth = dpToPx(2)
            } else {
                card.strokeColor = Color.parseColor("#262626")
                card.strokeWidth = dpToPx(1)
            }
        }

        if (item.isVideo) {
            imgFullMedia.visibility = View.GONE
            videoFullMedia.visibility = View.VISIBLE
            videoFullMedia.setVideoURI(item.uri)
            videoFullMedia.start()
        } else {
            videoFullMedia.visibility = View.GONE
            imgFullMedia.visibility = View.VISIBLE
            imgFullMedia.setImageBitmap(null)
            val targetUri = item.uri
            val appContext = requireContext().applicationContext
            ioExecutor?.execute {
                val bmp = loadFullBitmap(appContext, targetUri, 1600)
                activity?.runOnUiThread {
                    if (isAdded && mediaItems.getOrNull(currentIndex)?.uri == targetUri) {
                        imgFullMedia.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun deleteCurrentItem() {
        val item = mediaItems.getOrNull(currentIndex) ?: return
        val appContext = requireContext().applicationContext
        ioExecutor?.execute {
            val deleted = try {
                appContext.contentResolver.delete(item.uri, null, null) > 0
            } catch (_: Exception) {
                false
            }
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                if (deleted) {
                    Toast.makeText(requireContext(), "Deleted", Toast.LENGTH_SHORT).show()
                    (activity as? OnGalleryChangedListener)?.onGalleryChanged()
                    loadMedia()
                } else {
                    Toast.makeText(requireContext(), "Could not delete item", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    companion object {
        const val TAG = "InAppGalleryDialog"

        fun newInstance(): InAppGalleryDialogFragment = InAppGalleryDialogFragment()

        fun queryRetroMedia(context: Context): List<RetroMediaItem> {
            val results = mutableListOf<RetroMediaItem>()
            results.addAll(queryCollection(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false))
            results.addAll(queryCollection(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true))
            return results.sortedByDescending { it.dateAddedSec }
        }

        private fun queryCollection(
            context: Context,
            collectionUri: Uri,
            isVideo: Boolean
        ): List<RetroMediaItem> {
            val list = mutableListOf<RetroMediaItem>()
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_ADDED
            )
            val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            } else {
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
            }
            val selectionArgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf("%RetroCam%")
            } else {
                arrayOf("RETRO_%")
            }

            try {
                context.contentResolver.query(
                    collectionUri,
                    projection,
                    selection,
                    selectionArgs,
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val name = cursor.getString(nameCol) ?: ""
                        val dateAdded = cursor.getLong(dateCol)
                        val uri = ContentUris.withAppendedId(collectionUri, id)
                        list.add(RetroMediaItem(uri, name, dateAdded, isVideo))
                    }
                }
            } catch (_: Exception) {
                // Ignore query errors if storage is unavailable
            }
            return list
        }

        fun loadThumbnail(context: Context, item: RetroMediaItem, sizePx: Int): Bitmap? {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(item.uri, Size(sizePx, sizePx), null)
                } else if (item.isVideo) {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(context, item.uri)
                    val frame = retriever.getFrameAtTime(0)
                    retriever.release()
                    frame
                } else {
                    loadFullBitmap(context, item.uri, sizePx)
                }
            } catch (_: Exception) {
                null
            }
        }

        private fun loadFullBitmap(context: Context, uri: Uri, maxEdge: Int): Bitmap? {
            return try {
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
                val longest = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
                var sampleSize = 1
                while (longest / sampleSize > maxEdge) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}