package com.personal.retrocam

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class PhotoEditorDialogFragment : DialogFragment() {

    interface OnPhotoSavedListener {
        fun onPhotoSaved(savedUri: Uri)
    }

    private enum class EditorTab(val label: String) {
        STYLE("STYLE"),
        LIGHT("LIGHT"),
        COLOUR("COLOUR"),
        DAMAGE("DAMAGE"),
        EXTRAS("EXTRAS"),
        PRESETS("PRESETS")
    }

    private sealed class PopupTarget {
        data object CameraStyleTarget : PopupTarget()
        data class EffectTarget(val type: EditorEffectType) : PopupTarget()
    }

    private lateinit var sourceUri: Uri
    private lateinit var imgPreview: ImageView
    private lateinit var txtOriginalBadge: TextView
    private lateinit var txtCompareHint: TextView
    private lateinit var busyOverlay: View
    private lateinit var txtBusyMessage: TextView

    private lateinit var popupControlCard: MaterialCardView
    private lateinit var txtPopupTitle: TextView
    private lateinit var txtPopupValue: TextView
    private lateinit var btnPopupToggle: MaterialButton
    private lateinit var btnPopupRemove: MaterialButton
    private lateinit var seekPopupIntensity: SeekBar
    private lateinit var popupLightLeakScroll: HorizontalScrollView
    private lateinit var popupLightLeakContainer: LinearLayout

    private lateinit var activeBubblesScroll: HorizontalScrollView
    private lateinit var activeBubblesContainer: LinearLayout
    private lateinit var txtNoActiveEffects: TextView
    private lateinit var categoryTabContainer: LinearLayout
    private lateinit var effectPickerContainer: LinearLayout
    private lateinit var btnUndo: MaterialButton
    private lateinit var btnRedo: MaterialButton
    private lateinit var btnReset: MaterialButton
    private lateinit var btnSaveCopy: MaterialButton

    private var previewSource: Bitmap? = null
    private var renderedPreview: Bitmap? = null
    private var isComparingOriginal = false
    private var isSaving = false

    private var selectedTab: EditorTab = EditorTab.STYLE
    private var selectedTarget: PopupTarget? = null
    private var activeBubblePercentText: TextView? = null
    private var isBindingSeekBar = false

    private var editorState = EditorState()
    private val undoStack = ArrayDeque<EditorState>()
    private val redoStack = ArrayDeque<EditorState>()
    private var sliderDragStartState: EditorState? = null

    private val renderGeneration = AtomicInteger(0)
    private var renderExecutor: ExecutorService? = null
    private var saveExecutor: ExecutorService? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val uriStr = arguments?.getString(ARG_SOURCE_URI)
        if (uriStr.isNullOrEmpty()) {
            dismiss()
            return
        }
        sourceUri = Uri.parse(uriStr)
        renderExecutor = Executors.newSingleThreadExecutor()
        saveExecutor = Executors.newSingleThreadExecutor()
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
        val root = inflater.inflate(R.layout.dialog_photo_editor, container, false)
        imgPreview = root.findViewById(R.id.imgEditorPreview)
        txtOriginalBadge = root.findViewById(R.id.txtOriginalBadge)
        txtCompareHint = root.findViewById(R.id.txtCompareHint)
        busyOverlay = root.findViewById(R.id.editorBusyOverlay)
        txtBusyMessage = root.findViewById(R.id.txtBusyMessage)

        popupControlCard = root.findViewById(R.id.popupControlCard)
        txtPopupTitle = root.findViewById(R.id.txtPopupTitle)
        txtPopupValue = root.findViewById(R.id.txtPopupValue)
        btnPopupToggle = root.findViewById(R.id.btnPopupToggle)
        btnPopupRemove = root.findViewById(R.id.btnPopupRemove)
        seekPopupIntensity = root.findViewById(R.id.seekPopupIntensity)
        popupLightLeakScroll = root.findViewById(R.id.popupLightLeakScroll)
        popupLightLeakContainer = root.findViewById(R.id.popupLightLeakContainer)

        activeBubblesScroll = root.findViewById(R.id.activeBubblesScroll)
        activeBubblesContainer = root.findViewById(R.id.activeBubblesContainer)
        txtNoActiveEffects = root.findViewById(R.id.txtNoActiveEffects)
        categoryTabContainer = root.findViewById(R.id.categoryTabContainer)
        effectPickerContainer = root.findViewById(R.id.effectPickerContainer)
        btnUndo = root.findViewById(R.id.btnUndo)
        btnRedo = root.findViewById(R.id.btnRedo)
        btnReset = root.findViewById(R.id.btnReset)
        btnSaveCopy = root.findViewById(R.id.btnSaveCopy)

        root.findViewById<MaterialButton>(R.id.btnCloseEditor).setOnClickListener {
            if (!isSaving) dismiss()
        }

        btnUndo.setOnClickListener { performUndo() }
        btnRedo.setOnClickListener { performRedo() }
        btnReset.setOnClickListener { performReset() }
        btnSaveCopy.setOnClickListener { saveFullResCopy() }

        setupPopupControls()

        // Press-and-hold on the image to compare with the original
        imgPreview.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (previewSource != null) {
                        isComparingOriginal = true
                        imgPreview.setImageBitmap(previewSource)
                        txtOriginalBadge.visibility = View.VISIBLE
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isComparingOriginal) {
                        isComparingOriginal = false
                        imgPreview.setImageBitmap(renderedPreview ?: previewSource)
                        txtOriginalBadge.visibility = View.GONE
                    }
                    true
                }
                else -> false
            }
        }

        buildCategoryTabs()
        buildPickerBar()
        refreshBubblesAndPopup()
        updateHistoryButtons()
        loadInitialPreview()
        return root
    }

    override fun onDestroy() {
        super.onDestroy()
        renderExecutor?.shutdownNow()
        saveExecutor?.shutdownNow()
        renderExecutor = null
        saveExecutor = null
        previewSource?.recycle()
        previewSource = null
        renderedPreview?.recycle()
        renderedPreview = null
    }

    private fun setupPopupControls() {
        btnPopupToggle.setOnClickListener {
            when (val target = selectedTarget) {
                is PopupTarget.CameraStyleTarget -> {
                    commitStateChange(
                        editorState.copy(cameraStyleEnabled = !editorState.cameraStyleEnabled)
                    )
                }
                is PopupTarget.EffectTarget -> {
                    val updated = editorState.effects.map {
                        if (it.type == target.type) it.copy(enabled = !it.enabled) else it
                    }
                    commitStateChange(editorState.copy(effects = updated))
                }
                null -> Unit
            }
        }

        btnPopupRemove.setOnClickListener {
            when (val target = selectedTarget) {
                is PopupTarget.CameraStyleTarget -> {
                    selectedTarget = null
                    commitStateChange(editorState.copy(cameraStyleId = null))
                }
                is PopupTarget.EffectTarget -> {
                    selectedTarget = null
                    val updated = editorState.effects.filterNot { it.type == target.type }
                    commitStateChange(editorState.copy(effects = updated))
                }
                null -> Unit
            }
        }

        seekPopupIntensity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(sb: SeekBar?) {
                sliderDragStartState = editorState
            }

            override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                if (!fromUser || isBindingSeekBar) return
                txtPopupValue.text = "$value%"
                activeBubblePercentText?.text = "$value%"

                when (val target = selectedTarget) {
                    is PopupTarget.CameraStyleTarget -> {
                        editorState = editorState.copy(cameraStyleIntensity = value)
                        schedulePreviewRender()
                    }
                    is PopupTarget.EffectTarget -> {
                        val updated = editorState.effects.map {
                            if (it.type == target.type) it.copy(intensity = value) else it
                        }
                        editorState = editorState.copy(effects = updated)
                        schedulePreviewRender()
                    }
                    null -> Unit
                }
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val startState = sliderDragStartState
                sliderDragStartState = null
                if (startState != null && startState != editorState) {
                    pushUndoSnapshot(startState)
                    redoStack.clear()
                    updateHistoryButtons()
                }
            }
        })
    }

    private fun loadInitialPreview() {
        showBusy("LOADING PHOTO...")
        val appContext = requireContext().applicationContext
        renderExecutor?.execute {
            val bmp = PhotoEditorEngine.loadPreviewBitmap(appContext, sourceUri, maxEdge = 1080)
            activity?.runOnUiThread {
                if (!isAdded) {
                    bmp?.recycle()
                    return@runOnUiThread
                }
                hideBusy()
                if (bmp == null) {
                    Toast.makeText(requireContext(), "Could not load photo", Toast.LENGTH_SHORT).show()
                    dismiss()
                    return@runOnUiThread
                }
                previewSource = bmp
                imgPreview.setImageBitmap(bmp)
                schedulePreviewRender()
            }
        }
    }

    // --- STATE & HISTORY ---

    private fun commitStateChange(newState: EditorState) {
        if (newState == editorState) return
        pushUndoSnapshot(editorState)
        editorState = newState
        redoStack.clear()
        refreshAllUiAndRender()
    }

    private fun pushUndoSnapshot(snapshot: EditorState) {
        undoStack.addLast(snapshot)
        while (undoStack.size > MAX_HISTORY) {
            undoStack.removeFirst()
        }
    }

    private fun performUndo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(editorState)
        editorState = undoStack.removeLast()
        refreshAllUiAndRender()
    }

    private fun performRedo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(editorState)
        editorState = redoStack.removeLast()
        refreshAllUiAndRender()
    }

    private fun performReset() {
        if (editorState == EditorState()) return
        selectedTarget = null
        commitStateChange(EditorState())
    }

    private fun refreshAllUiAndRender() {
        buildPickerBar()
        refreshBubblesAndPopup()
        updateHistoryButtons()
        schedulePreviewRender()
    }

    private fun updateHistoryButtons() {
        val canUndo = undoStack.isNotEmpty()
        val canRedo = redoStack.isNotEmpty()
        val canReset = editorState != EditorState()

        btnUndo.isEnabled = canUndo
        btnUndo.alpha = if (canUndo) 1f else 0.3f

        btnRedo.isEnabled = canRedo
        btnRedo.alpha = if (canRedo) 1f else 0.3f

        btnReset.isEnabled = canReset
        btnReset.alpha = if (canReset) 1f else 0.3f
    }

    // --- CATEGORY TABS & PICKER BAR ---

    private fun buildCategoryTabs() {
        categoryTabContainer.removeAllViews()
        val ctx = requireContext()

        EditorTab.entries.forEach { tab ->
            val isSelected = tab == selectedTab
            val btn = MaterialButton(
                ctx,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = tab.label
                textSize = 9.5f
                typeface = Typeface.MONOSPACE
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                cornerRadius = dpToPx(14)
                strokeWidth = dpToPx(1)
                setPadding(dpToPx(11), 0, dpToPx(11), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(28)
                ).apply {
                    marginEnd = dpToPx(6)
                }

                if (isSelected) {
                    setTextColor(Color.BLACK)
                    backgroundTintList = ColorStateList.valueOf(Color.WHITE)
                    strokeColor = ColorStateList.valueOf(Color.WHITE)
                } else {
                    setTextColor(Color.parseColor("#888888"))
                    backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    strokeColor = ColorStateList.valueOf(Color.parseColor("#242424"))
                }

                setOnClickListener {
                    if (selectedTab != tab) {
                        selectedTab = tab
                        buildCategoryTabs()
                        buildPickerBar()
                    }
                }
            }
            categoryTabContainer.addView(btn)
        }
    }

    private fun buildPickerBar() {
        effectPickerContainer.removeAllViews()
        when (selectedTab) {
            EditorTab.STYLE -> buildCameraStylePicker()
            EditorTab.LIGHT -> buildEffectCategoryPicker(EffectCategory.LIGHT)
            EditorTab.COLOUR -> buildEffectCategoryPicker(EffectCategory.COLOUR)
            EditorTab.DAMAGE -> buildEffectCategoryPicker(EffectCategory.DAMAGE)
            EditorTab.EXTRAS -> buildEffectCategoryPicker(EffectCategory.EXTRAS)
            EditorTab.PRESETS -> buildPresetsPicker()
        }
    }

    private fun buildCameraStylePicker() {
        CameraStyles.all.forEach { style ->
            val isSelected = editorState.cameraStyleId == style.id
            val pill = createPickerPill(
                label = style.name.uppercase(),
                active = isSelected
            ) {
                if (isSelected) {
                    // Toggle popup open/closed for the active style
                    selectedTarget = if (selectedTarget == PopupTarget.CameraStyleTarget) {
                        null
                    } else {
                        PopupTarget.CameraStyleTarget
                    }
                    refreshBubblesAndPopup()
                } else {
                    val keepIntensity = if (editorState.cameraStyleId != null) {
                        editorState.cameraStyleIntensity
                    } else {
                        40
                    }
                    selectedTarget = PopupTarget.CameraStyleTarget
                    commitStateChange(
                        editorState.copy(
                            cameraStyleId = style.id,
                            cameraStyleIntensity = keepIntensity,
                            cameraStyleEnabled = true
                        )
                    )
                }
            }
            effectPickerContainer.addView(pill)
        }
    }

    private fun buildEffectCategoryPicker(category: EffectCategory) {
        val effects = EditorEffectType.entries.filter { it.category == category }
        effects.forEach { effectType ->
            val isAdded = editorState.effects.any { it.type == effectType }
            val pill = createPickerPill(
                label = effectType.label.uppercase(),
                active = isAdded
            ) {
                onEffectPickerTapped(effectType)
            }
            effectPickerContainer.addView(pill)
        }
    }

    private fun buildPresetsPicker() {
        val ctx = requireContext()

        // "+ SAVE MIX" pill
        val btnSavePreset = MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = "+ SAVE MIX"
            textSize = 10f
            typeface = Typeface.MONOSPACE
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            cornerRadius = dpToPx(16)
            strokeWidth = dpToPx(1)
            setPadding(dpToPx(12), 0, dpToPx(12), 0)
            setTextColor(Color.parseColor("#D71921"))
            strokeColor = ColorStateList.valueOf(Color.parseColor("#D71921"))
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpToPx(32)
            ).apply {
                marginEnd = dpToPx(8)
            }
            setOnClickListener { showSavePresetDialog() }
        }
        effectPickerContainer.addView(btnSavePreset)

        val presets = EditorPresetStore.loadAll(ctx)
        presets.forEach { preset ->
            val isBuiltIn = EditorPresetStore.isBuiltIn(preset)
            val isActive = editorState == preset.state

            val card = MaterialCardView(ctx).apply {
                radius = dpToPx(16).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(
                    if (isActive) Color.WHITE else Color.parseColor("#111111")
                )
                strokeWidth = dpToPx(1)
                strokeColor = if (isActive) Color.WHITE else Color.parseColor("#2A2A2A")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(32)
                ).apply {
                    marginEnd = dpToPx(8)
                }
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }

            val txtName = TextView(ctx).apply {
                text = preset.name.uppercase()
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextColor(if (isActive) Color.BLACK else Color.WHITE)
                setPadding(
                    dpToPx(12),
                    0,
                    dpToPx(if (isBuiltIn) 12 else 8),
                    0
                )
                setOnClickListener {
                    selectedTarget = null
                    commitStateChange(preset.state)
                }
            }
            row.addView(txtName)

            if (!isBuiltIn) {
                val txtDel = TextView(ctx).apply {
                    text = "✕"
                    textSize = 10f
                    typeface = Typeface.MONOSPACE
                    setTextColor(Color.parseColor("#D71921"))
                    setPadding(dpToPx(4), 0, dpToPx(10), 0)
                    setOnClickListener {
                        EditorPresetStore.deletePreset(ctx, preset.id)
                        buildPickerBar()
                        Toast.makeText(ctx, "Deleted ${preset.name}", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(txtDel)
            }

            card.addView(row)
            effectPickerContainer.addView(card)
        }
    }

    private fun showSavePresetDialog() {
        if (editorState == EditorState()) {
            Toast.makeText(requireContext(), "Add a style or effect first", Toast.LENGTH_SHORT).show()
            return
        }
        val ctx = requireContext()
        val input = EditText(ctx).apply {
            hint = "Preset name (e.g. Night 2006)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            typeface = Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#666666"))
            setPadding(dpToPx(18), dpToPx(14), dpToPx(18), dpToPx(14))
        }

        AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Save Preset")
            .setView(input)
            .setPositiveButton("SAVE") { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    Toast.makeText(ctx, "Enter a preset name", Toast.LENGTH_SHORT).show()
                } else {
                    EditorPresetStore.savePreset(ctx, name, editorState)
                    buildPickerBar()
                    Toast.makeText(ctx, "Saved preset \"$name\"", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun createPickerPill(label: String, active: Boolean, onClick: () -> Unit): MaterialButton {
        val ctx = requireContext()
        return MaterialButton(
            ctx,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = label
            textSize = 10f
            typeface = Typeface.MONOSPACE
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            cornerRadius = dpToPx(16)
            strokeWidth = dpToPx(1)
            setPadding(dpToPx(12), 0, dpToPx(12), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dpToPx(32)
            ).apply {
                marginEnd = dpToPx(8)
            }

            if (active) {
                setTextColor(Color.BLACK)
                backgroundTintList = ColorStateList.valueOf(Color.WHITE)
                strokeColor = ColorStateList.valueOf(Color.WHITE)
            } else {
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                strokeColor = ColorStateList.valueOf(Color.parseColor("#303030"))
            }

            setOnClickListener { onClick() }
        }
    }

    private fun onEffectPickerTapped(type: EditorEffectType) {
        val current = editorState.effects.toMutableList()

        // If already active, switch directly to its pop-up slider (or close if already open)
        if (current.any { it.type == type }) {
            val target = PopupTarget.EffectTarget(type)
            selectedTarget = if (selectedTarget == target) null else target
            refreshBubblesAndPopup()
            return
        }

        // Replace mutually exclusive effect (B&W <-> Sepia)
        val group = type.exclusiveGroup
        if (group != null) {
            val existingIdx = current.indexOfFirst { it.type.exclusiveGroup == group }
            if (existingIdx >= 0) {
                current[existingIdx] = ActiveEffect(type = type, intensity = type.defaultIntensity, enabled = true)
                selectedTarget = PopupTarget.EffectTarget(type)
                commitStateChange(editorState.copy(effects = current))
                return
            }
        }

        // Unlimited stacking
        current.add(ActiveEffect(type = type, intensity = type.defaultIntensity, enabled = true))
        selectedTarget = PopupTarget.EffectTarget(type)
        commitStateChange(editorState.copy(effects = current))
    }

    // --- CIRCULAR BUBBLES & FLOATING POP-UP ---

    private fun refreshBubblesAndPopup() {
        val style = editorState.cameraStyleId?.let { CameraCatalog.findStyle(it) }
        val sortedEffects = editorState.effects.sortedBy { it.type.category.order }

        // Clear selectedTarget if that item no longer exists (e.g. after Undo/Reset)
        when (val target = selectedTarget) {
            is PopupTarget.CameraStyleTarget -> {
                if (style == null) selectedTarget = null
            }
            is PopupTarget.EffectTarget -> {
                if (sortedEffects.none { it.type == target.type }) selectedTarget = null
            }
            null -> Unit
        }

        activeBubblePercentText = null
        activeBubblesContainer.removeAllViews()

        if (style == null && sortedEffects.isEmpty()) {
            activeBubblesScroll.visibility = View.GONE
            txtNoActiveEffects.visibility = View.VISIBLE
            popupControlCard.visibility = View.GONE
            txtCompareHint.visibility = View.VISIBLE
            return
        }

        txtNoActiveEffects.visibility = View.GONE
        activeBubblesScroll.visibility = View.VISIBLE

        // 1. Camera Style circle
        if (style != null) {
            val shortStyle = style.name.uppercase().take(5)
            val isSelected = selectedTarget == PopupTarget.CameraStyleTarget
            val bubble = createCircularBubble(
                shortTitle = shortStyle,
                percentText = if (editorState.cameraStyleEnabled) "${editorState.cameraStyleIntensity}%" else "OFF",
                enabled = editorState.cameraStyleEnabled,
                selected = isSelected,
                isStyle = true
            ) {
                selectedTarget = if (selectedTarget == PopupTarget.CameraStyleTarget) {
                    null
                } else {
                    PopupTarget.CameraStyleTarget
                }
                refreshBubblesAndPopup()
            }
            activeBubblesContainer.addView(bubble)
        }

        // 2. Active Effects circles (in pipeline order)
        sortedEffects.forEach { active ->
            val target = PopupTarget.EffectTarget(active.type)
            val isSelected = selectedTarget == target
            val bubble = createCircularBubble(
                shortTitle = active.type.shortLabel,
                percentText = if (active.enabled) "${active.intensity}%" else "OFF",
                enabled = active.enabled,
                selected = isSelected,
                isStyle = false
            ) {
                selectedTarget = if (selectedTarget == target) null else target
                refreshBubblesAndPopup()
            }
            activeBubblesContainer.addView(bubble)
        }

        bindPopupCard(style)
    }

    private fun createCircularBubble(
        shortTitle: String,
        percentText: String,
        enabled: Boolean,
        selected: Boolean,
        isStyle: Boolean,
        onClick: () -> Unit
    ): View {
        val ctx = requireContext()
        val sizePx = dpToPx(52)

        val card = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                marginEnd = dpToPx(10)
            }
            radius = (sizePx / 2f)
            cardElevation = 0f
            setCardBackgroundColor(
                when {
                    selected -> Color.WHITE
                    enabled -> Color.parseColor("#141414")
                    else -> Color.parseColor("#0A0A0A")
                }
            )
            strokeWidth = dpToPx(if (selected) 2 else 1)
            strokeColor = when {
                selected -> Color.WHITE
                isStyle && enabled -> Color.parseColor("#D71921")
                enabled -> Color.parseColor("#383838")
                else -> Color.parseColor("#222222")
            }
            setOnClickListener { onClick() }
        }

        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dpToPx(3), dpToPx(2), dpToPx(3), dpToPx(2))
        }

        val txtLabel = TextView(ctx).apply {
            text = shortTitle
            textSize = 8.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(
                when {
                    selected -> Color.BLACK
                    enabled -> Color.WHITE
                    else -> Color.parseColor("#555555")
                }
            )
        }

        val txtPct = TextView(ctx).apply {
            text = percentText
            textSize = 8f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setTextColor(
                when {
                    selected -> Color.parseColor("#D71921")
                    enabled -> Color.parseColor("#999999")
                    else -> Color.parseColor("#444444")
                }
            )
        }

        if (selected && enabled) {
            activeBubblePercentText = txtPct
        }

        inner.addView(txtLabel)
        inner.addView(txtPct)
        card.addView(inner)
        return card
    }

    private fun bindPopupCard(style: CameraStyle?) {
        val target = selectedTarget
        if (target == null) {
            popupControlCard.visibility = View.GONE
            txtCompareHint.visibility = View.VISIBLE
            return
        }

        txtCompareHint.visibility = View.GONE
        popupControlCard.visibility = View.VISIBLE

        when (target) {
            is PopupTarget.CameraStyleTarget -> {
                val activeStyle = style ?: run {
                    popupControlCard.visibility = View.GONE
                    return
                }
                txtPopupTitle.text = "STYLE • ${activeStyle.name.uppercase()}"
                txtPopupValue.text = "${editorState.cameraStyleIntensity}%"
                styleToggleButton(editorState.cameraStyleEnabled)
                bindSeekBar(editorState.cameraStyleIntensity, editorState.cameraStyleEnabled)
                popupLightLeakScroll.visibility = View.GONE
            }

            is PopupTarget.EffectTarget -> {
                val effect = editorState.effects.firstOrNull { it.type == target.type } ?: run {
                    popupControlCard.visibility = View.GONE
                    return
                }
                txtPopupTitle.text = "${effect.type.category.title} • ${effect.type.label.uppercase()}"
                txtPopupValue.text = "${effect.intensity}%"
                styleToggleButton(effect.enabled)
                bindSeekBar(effect.intensity, effect.enabled)

                if (effect.type == EditorEffectType.LIGHT_LEAK) {
                    popupLightLeakScroll.visibility = View.VISIBLE
                    buildLightLeakPositionButtons(effect)
                } else {
                    popupLightLeakScroll.visibility = View.GONE
                }
            }
        }
    }

    private fun styleToggleButton(enabled: Boolean) {
        btnPopupToggle.text = if (enabled) "ON" else "OFF"
        btnPopupToggle.setTextColor(if (enabled) Color.WHITE else Color.parseColor("#555555"))
        btnPopupToggle.strokeColor = ColorStateList.valueOf(
            if (enabled) Color.WHITE else Color.parseColor("#2C2C2C")
        )
    }

    private fun bindSeekBar(progress: Int, enabled: Boolean) {
        isBindingSeekBar = true
        seekPopupIntensity.progress = progress
        seekPopupIntensity.isEnabled = enabled
        seekPopupIntensity.alpha = if (enabled) 1f else 0.35f
        isBindingSeekBar = false
    }

    private fun buildLightLeakPositionButtons(active: ActiveEffect) {
        val ctx = requireContext()
        popupLightLeakContainer.removeAllViews()

        val lbl = TextView(ctx).apply {
            text = "FROM:"
            textSize = 9f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#777777"))
            setPadding(0, 0, dpToPx(6), 0)
        }
        popupLightLeakContainer.addView(lbl)

        LightLeakPosition.entries.forEach { pos ->
            val isSelected = active.lightLeakPosition == pos
            val btn = MaterialButton(
                ctx,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = pos.label
                textSize = 8.5f
                typeface = Typeface.MONOSPACE
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                cornerRadius = dpToPx(11)
                strokeWidth = dpToPx(1)
                setPadding(dpToPx(8), 0, dpToPx(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dpToPx(24)
                ).apply {
                    marginEnd = dpToPx(5)
                }

                if (isSelected) {
                    setTextColor(Color.BLACK)
                    backgroundTintList = ColorStateList.valueOf(Color.WHITE)
                    strokeColor = ColorStateList.valueOf(Color.WHITE)
                } else {
                    setTextColor(Color.parseColor("#888888"))
                    backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    strokeColor = ColorStateList.valueOf(Color.parseColor("#2A2A2A"))
                }

                setOnClickListener {
                    if (active.lightLeakPosition != pos) {
                        val updated = editorState.effects.map {
                            if (it.type == EditorEffectType.LIGHT_LEAK) {
                                it.copy(lightLeakPosition = pos)
                            } else {
                                it
                            }
                        }
                        commitStateChange(editorState.copy(effects = updated))
                    }
                }
            }
            popupLightLeakContainer.addView(btn)
        }
    }

    // --- RENDER & SAVE ---

    private fun schedulePreviewRender() {
        val src = previewSource ?: return
        val stateSnapshot = editorState
        val gen = renderGeneration.incrementAndGet()

        renderExecutor?.execute {
            if (gen != renderGeneration.get()) return@execute
            val result = PhotoEditorEngine.render(src, stateSnapshot, isFinalExport = false)
            activity?.runOnUiThread {
                if (!isAdded || gen != renderGeneration.get()) {
                    result.recycle()
                    return@runOnUiThread
                }
                val old = renderedPreview
                renderedPreview = result
                if (!isComparingOriginal) {
                    imgPreview.setImageBitmap(result)
                }
                if (old != null && old !== previewSource && old !== result) {
                    old.recycle()
                }
            }
        }
    }

    private fun saveFullResCopy() {
        if (isSaving) return
        isSaving = true
        btnSaveCopy.isEnabled = false
        showBusy("RENDERING FULL-RES...")

        val appContext = requireContext().applicationContext
        val stateSnapshot = editorState

        saveExecutor?.execute {
            val savedUri = PhotoEditorEngine.saveEditedCopy(appContext, sourceUri, stateSnapshot)
            activity?.runOnUiThread {
                isSaving = false
                if (!isAdded) return@runOnUiThread
                hideBusy()
                btnSaveCopy.isEnabled = true

                if (savedUri != null) {
                    Toast.makeText(requireContext(), "Saved new copy to RetroCam", Toast.LENGTH_SHORT).show()
                    (parentFragment as? OnPhotoSavedListener)?.onPhotoSaved(savedUri)
                    (activity as? InAppGalleryDialogFragment.OnGalleryChangedListener)?.onGalleryChanged()
                    dismiss()
                } else {
                    Toast.makeText(requireContext(), "Save failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showBusy(message: String) {
        txtBusyMessage.text = message
        busyOverlay.visibility = View.VISIBLE
    }

    private fun hideBusy() {
        busyOverlay.visibility = View.GONE
    }

    private fun dpToPx(dp: Int): Int = (dp * resources.displayMetrics.density).toInt()

    companion object {
        private const val ARG_SOURCE_URI = "source_uri"
        private const val MAX_HISTORY = 30
        const val TAG = "PhotoEditorDialog"

        fun newInstance(sourceUri: Uri): PhotoEditorDialogFragment {
            return PhotoEditorDialogFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_SOURCE_URI, sourceUri.toString())
                }
            }
        }
    }
}