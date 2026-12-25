package com.personal.retrocam

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class CameraPickerDialogFragment : DialogFragment() {

    interface OnCameraPickedListener {
        fun onCameraPicked(style: CameraStyle)
    }

    private var selectedStyleId: String = ""
    private var selectedCategoryIndex: Int = 0
    private val tabButtons = mutableListOf<MaterialButton>()

    private lateinit var tabsContainer: LinearLayout
    private lateinit var gridContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        selectedStyleId = arguments?.getString(ARG_SELECTED_STYLE_ID).orEmpty()

        // Default to the first category that contains the currently selected camera
        val initialIdx = CameraCatalog.categories.indexOfFirst { selectedStyleId in it.cameraIds }
        if (initialIdx >= 0) {
            selectedCategoryIndex = initialIdx
        }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).apply {
            window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.dialog_camera_picker, container, false)
        tabsContainer = root.findViewById(R.id.categoryTabsContainer)
        gridContainer = root.findViewById(R.id.cameraGridContainer)

        root.findViewById<MaterialButton>(R.id.btnClosePicker).setOnClickListener {
            dismiss()
        }

        buildCategoryTabs()
        renderCategoryGrid()
        return root
    }

    private fun buildCategoryTabs() {
        tabsContainer.removeAllViews()
        tabButtons.clear()
        val ctx = requireContext()
        val spacingPx = dpToPx(8)

        CameraCatalog.categories.forEachIndexed { index, category ->
            val btn = MaterialButton(
                ctx,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = category.title
                textSize = 11f
                typeface = Typeface.MONOSPACE
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                cornerRadius = dpToPx(16)
                strokeWidth = dpToPx(1)
                setPadding(dpToPx(14), 0, dpToPx(14), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(32)
                ).apply {
                    marginEnd = spacingPx
                }
                setOnClickListener {
                    selectedCategoryIndex = index
                    updateTabStyles()
                    renderCategoryGrid()
                }
            }
            tabsContainer.addView(btn)
            tabButtons.add(btn)
        }
        updateTabStyles()
    }

    private fun updateTabStyles() {
        tabButtons.forEachIndexed { index, btn ->
            val isActive = index == selectedCategoryIndex
            if (isActive) {
                btn.setTextColor(Color.BLACK)
                btn.backgroundTintList = ColorStateList.valueOf(Color.WHITE)
                btn.strokeColor = ColorStateList.valueOf(Color.WHITE)
            } else {
                btn.setTextColor(Color.parseColor("#AAAAAA"))
                btn.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.strokeColor = ColorStateList.valueOf(Color.parseColor("#333333"))
            }
        }
    }

    private fun renderCategoryGrid() {
        gridContainer.removeAllViews()
        val ctx = requireContext()
        val inflater = LayoutInflater.from(ctx)
        val category = CameraCatalog.categories[selectedCategoryIndex]
        val items = CameraCatalog.itemsForCategory(category)
        val gapPx = dpToPx(12)

        for (i in items.indices step 2) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = gapPx
                }
            }

            val leftCard = createCameraCard(inflater, row, items[i])
            (leftCard.layoutParams as LinearLayout.LayoutParams).marginEnd = gapPx / 2
            row.addView(leftCard)

            if (i + 1 < items.size) {
                val rightCard = createCameraCard(inflater, row, items[i + 1])
                (rightCard.layoutParams as LinearLayout.LayoutParams).marginStart = gapPx / 2
                row.addView(rightCard)
            } else {
                // Keep single card in last row aligned to 2-column width
                val spacer = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = gapPx / 2
                    }
                }
                row.addView(spacer)
            }

            gridContainer.addView(row)
        }
    }

    private fun createCameraCard(
        inflater: LayoutInflater,
        parent: ViewGroup,
        item: CameraItem
    ): View {
        val ctx = requireContext()
        val cardView = inflater.inflate(R.layout.item_camera_card, parent, false) as MaterialCardView
        val imgPhoto = cardView.findViewById<ImageView>(R.id.imgCameraPhoto)
        val placeholder = cardView.findViewById<View>(R.id.placeholderContainer)
        val txtPlaceholderModel = cardView.findViewById<TextView>(R.id.txtPlaceholderModel)
        val txtName = cardView.findViewById<TextView>(R.id.txtCameraName)
        val txtDesc = cardView.findViewById<TextView>(R.id.txtCameraDesc)

        val style = CameraCatalog.findStyle(item.styleId)
        val isAvailable = style != null
        val isSelected = isAvailable && item.styleId == selectedStyleId

        val drawableRes = CameraCatalog.resolveDrawableRes(ctx, item.imageName)
        if (drawableRes != 0) {
            imgPhoto.setImageResource(drawableRes)
            imgPhoto.visibility = View.VISIBLE
            placeholder.visibility = View.GONE
        } else {
            imgPhoto.visibility = View.GONE
            placeholder.visibility = View.VISIBLE
            txtPlaceholderModel.text = item.name
        }

        txtName.text = item.name

        if (isAvailable && style != null) {
            cardView.alpha = 1f
            cardView.isEnabled = true
            txtDesc.text = item.description
            txtDesc.setTextColor(Color.parseColor("#999999"))

            if (isSelected) {
                cardView.strokeColor = Color.WHITE
                cardView.strokeWidth = dpToPx(2)
                cardView.setCardBackgroundColor(Color.parseColor("#1C1C1C"))
            } else {
                cardView.strokeColor = Color.parseColor("#2A2A2A")
                cardView.strokeWidth = dpToPx(1)
                cardView.setCardBackgroundColor(Color.parseColor("#111111"))
            }

            cardView.setOnClickListener {
                (activity as? OnCameraPickedListener)?.onCameraPicked(style)
                dismiss()
            }
        } else {
            cardView.alpha = 0.4f
            cardView.isEnabled = false
            cardView.isClickable = false
            cardView.strokeColor = Color.parseColor("#222222")
            cardView.strokeWidth = dpToPx(1)
            txtDesc.text = "Coming soon"
            txtDesc.setTextColor(Color.parseColor("#777777"))
        }

        return cardView
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    companion object {
        private const val ARG_SELECTED_STYLE_ID = "selected_style_id"
        const val TAG = "CameraPickerDialog"

        fun newInstance(selectedStyleId: String): CameraPickerDialogFragment {
            return CameraPickerDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_SELECTED_STYLE_ID, selectedStyleId)
                }
            }
        }
    }
}