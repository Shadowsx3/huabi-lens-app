package com.huabi.lens.ui

import android.annotation.SuppressLint
import com.huabi.lens.capture.CaptureBackendResolver
import android.content.DialogInterface
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.huabi.lens.MainActivity
import com.huabi.lens.Prefs
import com.huabi.lens.RegionEntry
import com.huabi.lens.R
import com.huabi.lens.applyAccentOverlay
import com.huabi.lens.applyDialogEdgeToEdge
import com.huabi.lens.fullScreenDialogTheme
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.huabi.lens.themeColor

class RegionPickerSheet : DialogFragment() {

    var onSaved: (() -> Unit)? = null
    /** Region the user wants to one-shot, plus the display segment the
     *  picker is currently targeting. The display id needs to thread up
     *  to MainActivity so the override + capture both land on the
     *  segment the user was looking at — not [CaptureService.primaryGameDisplayId],
     *  which can be a different display in multi-display selections. */
    var onTranslateOnce: ((RegionEntry, Int) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private lateinit var prefs: Prefs
    private var workingList: MutableList<RegionEntry> = mutableListOf()
    private var selectedId: String = ""
    private var isEditMode = false

    /** Displays the user has selected for capture (insertion-order from
     *  [Prefs.captureDisplayIds]), filtered to ids the system can still
     *  resolve. Drives the segmented control's contents. */
    private var selectedDisplayIds: List<Int> = emptyList()
    /** The display the segmented control currently has selected. All region
     *  reads/writes during this picker session key off this id. */
    private var activeDisplayId: Int = Display.DEFAULT_DISPLAY

    private lateinit var recyclerView: RecyclerView
    private lateinit var btnEdit: Button
    private lateinit var tvTitle: TextView
    private lateinit var displaySegmentedControl: FrameLayout
    private lateinit var adapter: RegionAdapter
    private var displayListener: DisplayManager.DisplayListener? = null
    private var registeredDisplayManager: DisplayManager? = null
    private var lastDisplayRotation: Int = -1
    private var itemTouchHelper: ItemTouchHelper? = null

    /** Resolved on demand from [activeDisplayId]; null if the display has
     *  been hot-unplugged between the segment switch and the lookup. */
    private val gameDisplay: Display?
        get() = displayManager()?.getDisplay(activeDisplayId)

    private fun displayManager(): DisplayManager? =
        context?.getSystemService(android.content.Context.DISPLAY_SERVICE)
            as? DisplayManager

    override fun getTheme(): Int = fullScreenDialogTheme(requireContext())

    override fun onCreateDialog(savedInstanceState: Bundle?): android.app.Dialog {
        val dialog = super.onCreateDialog(savedInstanceState)
        applyAccentOverlay(dialog.context.theme, requireContext())
        return dialog
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.sheet_region_picker, container, false)

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setWindowAnimations(R.style.AnimSlideBottom)
            applyDialogEdgeToEdge(this, requireContext())
        }
        // Register here (not in onViewCreated) so hotplug/rotation updates
        // resume after the sheet is backgrounded and returned to.
        registerDisplayListener()
    }

    private fun registerDisplayListener() {
        unregisterDisplayListener()
        val dm = displayManager() ?: return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {
                if (!isAdded || displayId !in selectedDisplayIds) return
                onSelectedDisplayUnplugged(displayId)
            }
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != activeDisplayId) return
                val newRotation = gameDisplay?.rotation ?: return
                if (newRotation != lastDisplayRotation) {
                    lastDisplayRotation = newRotation
                    if (::adapter.isInitialized) adapter.submitList()
                }
            }
        }
        lastDisplayRotation = gameDisplay?.rotation ?: -1
        displayListener = listener
        registeredDisplayManager = dm
        dm.registerDisplayListener(listener, null)
    }

    private fun unregisterDisplayListener() {
        val listener = displayListener ?: return
        displayListener = null
        registeredDisplayManager?.unregisterDisplayListener(listener)
        registeredDisplayManager = null
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(sys.left, sys.top, sys.right, maxOf(sys.bottom, ime.bottom))
            WindowInsetsCompat.CONSUMED
        }

        prefs = Prefs(requireContext())
        workingList = prefs.getRegionList().toMutableList()

        // Resolve the user's selected-for-capture displays (Settings → display
        // picker writes [Prefs.captureDisplayIds]), narrowed to what the active
        // backend can actually capture — MediaProjection collapses this to the
        // default display, and the accessibility backend drops displays that
        // are no longer connected (since 2026-10-14). The existence filter
        // below is a belt over that, so a hot-unplugged-but-persisted entry
        // can never leave the segmented control with a dead segment.
        val dm = displayManager()
        selectedDisplayIds = CaptureBackendResolver.active()
            .capturableTargets(requireContext(), prefs.captureDisplayIds)
            .filter { dm?.getDisplay(it) != null }
            .ifEmpty { listOf(Display.DEFAULT_DISPLAY) }

        // Default to the first selected display Huabi Lens is NOT
        // foregrounded on — the user is configuring the screen they're
        // looking at game content on, not the one currently holding the app.
        // MainActivity.foregroundDisplayId is set in onResume before
        // openRegionPickerInline runs, so reading it here is safe.
        // Prefer the display last picked in this sheet (remembered across
        // opens), falling back to the first selected display Huabi Lens is
        // not foregrounded on.
        activeDisplayId = prefs.regionPickerDisplayId
            .takeIf { it in selectedDisplayIds }
            ?: selectedDisplayIds.firstOrNull { it != MainActivity.foregroundDisplayId }
            ?: selectedDisplayIds.first()
        prefs.regionPickerDisplayId = activeDisplayId

        selectedId = resolveSelectionForActiveDisplay()

        recyclerView = view.findViewById(R.id.regionRecyclerView)
        btnEdit      = view.findViewById(R.id.btnEditRegion)
        tvTitle      = view.findViewById(R.id.tvRegionPickerTitle)
        displaySegmentedControl = view.findViewById(R.id.displaySegmentedControl)
        setupDisplaySegmentedControl()

        view.findViewById<View>(R.id.btnAddRegion).setOnClickListener {
            if (isEditMode) exitEditMode()
            openAddCustomSheet()
        }

        btnEdit.setOnClickListener {
            if (isEditMode) exitEditMode() else enterEditMode()
        }

        adapter = RegionAdapter()
        recyclerView.layoutManager = LinearLayoutManager(requireContext())
        recyclerView.adapter = adapter

        // Inset divider between rows (matching settings card style)
        val dividerDrawable = android.graphics.drawable.GradientDrawable().apply {
            setSize(0, (1 * resources.displayMetrics.density).toInt())
            setColor(requireContext().themeColor(R.attr.ptDivider))
        }
        val dividerDecoration = object : RecyclerView.ItemDecoration() {
            private val insetStart = (resources.getDimension(R.dimen.pt_row_h_padding)).toInt()
            override fun onDraw(c: android.graphics.Canvas, parent: RecyclerView, state: RecyclerView.State) {
                val left = parent.paddingLeft + insetStart
                val right = parent.width - parent.paddingRight
                for (i in 0 until parent.childCount - 1) {
                    val child = parent.getChildAt(i)
                    val top = child.bottom + (child.layoutParams as RecyclerView.LayoutParams).bottomMargin
                    val bottom = top + (1 * resources.displayMetrics.density).toInt()
                    dividerDrawable.setBounds(left, top, right, bottom)
                    dividerDrawable.draw(c)
                }
            }
        }
        recyclerView.addItemDecoration(dividerDecoration)
        setupDragHelper()
        adapter.submitList()

        showSelectedOverlay()

        // React to live mode changes while the sheet is visible
        com.huabi.lens.CaptureService.instance?.liveModeState?.observe(viewLifecycleOwner) { live ->
            if (live) {
                CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
            } else {
                showSelectedOverlay()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        showSelectedOverlay()
    }

    /** App went to background: kill the overlay immediately so it doesn't get stuck. */
    override fun onStop() {
        CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        unregisterDisplayListener()
        super.onStop()
        if (showsDialog) dismissAllowingStateLoss()
    }

    override fun onDismiss(dialog: DialogInterface) {
        CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        super.onDismiss(dialog)
    }

    // ── Edit mode ─────────────────────────────────────────────────────────

    /** Re-read the persisted list so prefs stays the single source of truth
     *  (mutations in edit mode save immediately, including reorder/delete). */
    private fun reloadFromPrefs() {
        workingList = prefs.getRegionList().toMutableList()
    }

    /** Stored selection for the active display, falling back to the first
     *  saved region when the stored id is empty or no longer exists. */
    private fun resolveSelectionForActiveDisplay(): String {
        val stored = prefs.selectedRegionIdForDisplay(activeDisplayId)
        return stored.takeIf { id -> workingList.any { it.id == id } }
            ?: workingList.firstOrNull()?.id
            ?: ""
    }

    /** Persist [workingList] now and keep the stored selection ids honest. */
    private fun persistWorkingList() {
        prefs.setRegionList(workingList)
        prefs.pruneSelectedRegionIds()
    }

    /** Refresh [selectedId] after a mutation and persist a fallback selection
     *  (or hide the preview when the list is now empty). */
    private fun syncSelectionAfterMutation() {
        val stored = prefs.selectedRegionIdForDisplay(activeDisplayId)
        val next = stored.takeIf { id -> workingList.any { it.id == id } }
            ?: workingList.firstOrNull()?.id
            ?: ""
        selectedId = next
        if (next.isNotEmpty()) {
            if (next != stored) prefs.setSelectedRegionIdForDisplay(activeDisplayId, next)
        } else {
            CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        }
    }

    private fun enterEditMode() {
        reloadFromPrefs()
        selectedId = resolveSelectionForActiveDisplay()
        isEditMode = true
        btnEdit.text = getString(R.string.label_done)
        tvTitle.text = getString(R.string.region_picker_editing_title)
        applyTitleVisibility()
        adapter.submitList()
        itemTouchHelper?.attachToRecyclerView(recyclerView)
    }

    private fun exitEditMode() {
        // Every edit-mode mutation already saved to prefs; only reconcile.
        prefs.pruneSelectedRegionIds()
        reloadFromPrefs()
        selectedId = resolveSelectionForActiveDisplay()
        isEditMode = false
        btnEdit.text = getString(R.string.label_edit)
        tvTitle.text = getString(R.string.label_select_region)
        applyTitleVisibility()
        itemTouchHelper?.attachToRecyclerView(null)
        adapter.submitList()
        showSelectedOverlay()
    }

    // ── Display segmented control ─────────────────────────────────────────

    /** Build per-display pill segments when the user has more than one
     *  display selected for capture, and toggle which of the title TextView
     *  vs. the pill toggle is visible. Re-callable so display-removal can
     *  rebuild against the new set. Uses the shared [buildPillToggle]
     *  helper for the same sliding-pill look as the Settings overlay-mode
     *  toggle. */
    private fun setupDisplaySegmentedControl() {
        if (selectedDisplayIds.size <= 1) {
            displaySegmentedControl.removeAllViews()
            applyTitleVisibility()
            return
        }
        buildPillToggle(
            container = displaySegmentedControl,
            options = selectedDisplayIds.map { id -> displayLabelFor(id) to id },
            selected = activeDisplayId,
            onSelect = { newId -> onActiveDisplayChanged(newId) },
        )
        applyTitleVisibility()
    }

    /** Apply the right title-area visibility for the current edit mode +
     *  display-count state. Multi-display non-edit shows the segmented
     *  control; everything else shows the TextView. */
    private fun applyTitleVisibility() {
        val multiDisplay = selectedDisplayIds.size > 1
        if (multiDisplay && !isEditMode) {
            tvTitle.visibility = View.GONE
            displaySegmentedControl.visibility = View.VISIBLE
        } else {
            tvTitle.visibility = View.VISIBLE
            displaySegmentedControl.visibility = View.GONE
        }
    }

    /** Switch the picker to a different selected display: reload that
     *  display's stored region selection, refresh thumbnails (display
     *  rotation/aspect can differ), and re-target the live preview rect. */
    private fun onActiveDisplayChanged(newId: Int) {
        if (newId == activeDisplayId) return
        // Drop the preview on the old display before drawing on the new
        // one so the picker's accessibility-overlay rect doesn't linger.
        CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        activeDisplayId = newId
        prefs.regionPickerDisplayId = newId
        selectedId = resolveSelectionForActiveDisplay()
        lastDisplayRotation = gameDisplay?.rotation ?: -1
        adapter.submitList()
        showSelectedOverlay()
    }

    /** A display the user had selected for capture went away. Drop it from
     *  our local segment list. If it was the active one, fall through to a
     *  surviving id; if no displays remain, dismiss the picker. */
    private fun onSelectedDisplayUnplugged(removedId: Int) {
        val remaining = selectedDisplayIds.filterNot { it == removedId }
        if (remaining.isEmpty()) {
            CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
            if (showsDialog) dismissAllowingStateLoss()
            else onClose?.invoke()
            return
        }
        selectedDisplayIds = remaining
        if (removedId == activeDisplayId) {
            val nextId = remaining.first()
            // Reset state and rebuild the segmented control around the new
            // active id; setupDisplaySegmentedControl() will check the
            // matching segment and applyTitleVisibility() handles the
            // single-display fallback (no segmented control at all).
            activeDisplayId = nextId
            prefs.regionPickerDisplayId = nextId
            selectedId = resolveSelectionForActiveDisplay()
            lastDisplayRotation = gameDisplay?.rotation ?: -1
            setupDisplaySegmentedControl()
            adapter.submitList()
            showSelectedOverlay()
        } else {
            // Active display unchanged — just rebuild the segmented control
            // so the unplugged segment disappears.
            setupDisplaySegmentedControl()
        }
    }

    /** User-facing label for a segmented-control button. Prefers the
     *  system-provided [Display.getName] (e.g. "Built-in Screen", "USB-C");
     *  falls back to a localized display label with the id when the name is
     *  missing or duplicated across displays in this set. The pill TextView
     *  handles width-based ellipsization at render time, so we don't
     *  pre-truncate here. */
    private fun displayLabelFor(displayId: Int): String {
        val display = displayManager()?.getDisplay(displayId)
        val rawName = display?.name?.trim().orEmpty()
        val nameIsDuplicated = rawName.isNotEmpty() && selectedDisplayIds.count { other ->
            other != displayId &&
                displayManager()?.getDisplay(other)?.name?.trim() == rawName
        } > 0
        if (rawName.isEmpty() || nameIsDuplicated) return displayFallbackLabel(displayId)
        return rawName
    }

    /** Localized fallback for a display with no usable system name. */
    private fun displayFallbackLabel(displayId: Int): String =
        getString(R.string.display_fallback_name, displayId)

    // ── Drag-to-reorder ──────────────────────────────────────────────────

    private fun setupDragHelper() {
        val callback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                if (from == to) return false
                if (from !in workingList.indices || to !in workingList.indices) return false
                val item = workingList.removeAt(from)
                workingList.add(to, item)
                adapter.notifyItemMoved(from, to)
                // Persist immediately: a reorder must survive leaving edit mode,
                // backgrounding the sheet, or opening a row's editor next.
                prefs.setRegionList(workingList)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun isLongPressDragEnabled() = false
        }
        itemTouchHelper = ItemTouchHelper(callback)
    }

    // ── Actions ────────────────────────────────────────────────────────────

    private fun deleteItemById(id: String) {
        val index = workingList.indexOfFirst { it.id == id }
        if (index < 0) return
        workingList.removeAt(index)
        // Deleting the last region leaves an empty list rather than silently
        // repopulating defaults; capture falls back to full screen meanwhile.
        persistWorkingList()
        adapter.submitList()
        syncSelectionAfterMutation()
        showSelectedOverlay()
    }

    // ── Sheets ──────────────────────────────────────────────────────────

    private fun openEditSheet(regionId: String) {
        if (childFragmentManager.findFragmentByTag(AddCustomRegionSheet.TAG) != null) return
        // Resolve by stable id against the persisted list so a reorder or
        // deletion can never make this edit hit the wrong saved region.
        reloadFromPrefs()
        val index = workingList.indexOfFirst { it.id == regionId }
        if (index < 0) {
            adapter.submitList()
            showSelectedOverlay()
            return
        }
        val entry = workingList[index]
        CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        AddCustomRegionSheet().also { sheet ->
            sheet.gameDisplay = gameDisplay
            sheet.initRegion(entry, index)
            sheet.onRegionEdited = { _ ->
                reloadFromPrefs()
                selectedId = resolveSelectionForActiveDisplay()
                adapter.submitList()
                showSelectedOverlay()
            }
            sheet.onTranslateOnce = { region ->
                CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
                if (showsDialog) dismissAllowingStateLoss()
                onTranslateOnce?.invoke(region, activeDisplayId)
            }
            sheet.onDismissed = {
                if (isAdded && !isDetached) {
                    reloadFromPrefs()
                    selectedId = resolveSelectionForActiveDisplay()
                    adapter.submitList()
                    showSelectedOverlay()
                }
            }
        }.show(childFragmentManager, AddCustomRegionSheet.TAG)
    }

    private fun openAddCustomSheet() {
        if (childFragmentManager.findFragmentByTag(AddCustomRegionSheet.TAG) != null) return
        CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
        AddCustomRegionSheet().also { sheet ->
            sheet.gameDisplay = gameDisplay
            sheet.onRegionAdded = { newEntry ->
                prefs.setSelectedRegionIdForDisplay(activeDisplayId, newEntry.id)
                CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
                onSaved?.invoke()
                if (showsDialog) dismissAllowingStateLoss()
            }
            sheet.onDismissed = {
                if (isAdded && !isDetached) {
                    reloadFromPrefs()
                    selectedId = resolveSelectionForActiveDisplay()
                    adapter.submitList()
                    showSelectedOverlay()
                }
            }
            sheet.onTranslateOnce = { region ->
                CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
                if (showsDialog) dismissAllowingStateLoss()
                onTranslateOnce?.invoke(region, activeDisplayId)
            }
        }.show(childFragmentManager, AddCustomRegionSheet.TAG)
    }

    /** Reload the region list from prefs and refresh the UI. */
    fun refreshFromPrefs() {
        if (!isAdded || isDetached) return
        reloadFromPrefs()
        selectedId = resolveSelectionForActiveDisplay()
        adapter.submitList()
        showSelectedOverlay()
    }

    /** Re-show the persistent region preview after it was torn down out from
     *  under us. A hold-to-translate launched from the picker runs a one-shot
     *  whose post-capture region flash shares the single indicator slot with
     *  this preview and force-removes it; the hold-end path only restores
     *  overlays in live mode, so the non-live picker preview needs an explicit
     *  re-show when the user releases the button. */
    fun reshowSelectedOverlay() {
        if (!isAdded || isDetached) return
        showSelectedOverlay()
    }

    // ── Overlay helpers ────────────────────────────────────────────────────

    private val isLive get() = com.huabi.lens.CaptureService.instance?.liveModeState?.value == true

    private fun showSelectedOverlay() {
        if (isLive) return
        // Don't re-show the picker overlay while the region drag editor is active
        if (CaptureBackendResolver.activeOverlayUi?.isRegionEditorActive == true) return
        val display = gameDisplay ?: return
        val e = workingList.find { it.id == selectedId } ?: workingList.firstOrNull()
        if (e == null) {
            CaptureBackendResolver.activeOverlayUi?.hideRegionOverlay()
            return
        }
        CaptureBackendResolver.activeOverlayUi?.showRegionOverlay(display, e)
    }

    // ── RecyclerView Adapter ──────────────────────────────────────────────

    private inner class RegionAdapter : RecyclerView.Adapter<RegionAdapter.VH>() {

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val radio: RadioButton = itemView.findViewById(R.id.radioRegion)
            val preview: RegionPreviewView = itemView.findViewById(R.id.regionPreview)
            val label: TextView = itemView.findViewById(R.id.tvRegionLabel)
            val dragHandle: ImageView = itemView.findViewById(R.id.dragHandle)
            val btnDelete: ImageView = itemView.findViewById(R.id.btnDeleteRegion)
        }

        @SuppressLint("NotifyDataSetChanged")
        fun submitList() {
            notifyDataSetChanged()
        }

        override fun getItemCount() = workingList.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_region_row, parent, false)
            val vh = VH(view)
            // The row XML sizes the drag handle and delete icon below a
            // comfortable touch target; enlarge them to 44dp while leaving
            // the drawn glyphs centered.
            val minTouch = (44 * parent.context.resources.displayMetrics.density).toInt()
            vh.dragHandle.layoutParams = vh.dragHandle.layoutParams.apply {
                width = maxOf(width, minTouch)
                height = maxOf(height, minTouch)
            }
            vh.btnDelete.layoutParams = vh.btnDelete.layoutParams.apply {
                width = maxOf(width, minTouch)
                height = maxOf(height, minTouch)
            }
            return vh
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: VH, position: Int) {
            val entry = workingList[position]
            val ctx = holder.itemView.context
            val dp = ctx.resources.displayMetrics.density
            val radius = ctx.resources.getDimension(R.dimen.pt_radius)
            val count = workingList.size

            holder.label.text = entry.displayName(ctx)
            val isSelected = entry.id == selectedId
            holder.radio.isChecked = isSelected
            val accentC = ctx.themeColor(R.attr.ptAccent)
            val dividerColor = ctx.themeColor(R.attr.ptDivider)

            // Region preview thumbnail — swap physical dims based on rotation
            val display = gameDisplay
            if (display != null) {
                val pw = display.mode.physicalWidth.toFloat()
                val ph = display.mode.physicalHeight.toFloat()
                val rotated = display.rotation == android.view.Surface.ROTATION_90
                    || display.rotation == android.view.Surface.ROTATION_270
                val dw = if (rotated) ph else pw
                val dh = if (rotated) pw else ph
                holder.preview.setDisplayRatio(dw / dh)
            }
            holder.preview.surfaceColor = ctx.themeColor(R.attr.ptSurface)
            holder.preview.accentColor = accentC
            holder.preview.mutedColor = ctx.themeColor(R.attr.ptTextMuted)
            holder.preview.setRegion(entry.top, entry.bottom, entry.left, entry.right)
            holder.preview.setRegionSelected(isSelected)
            holder.radio.buttonTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accentC, dividerColor)
            )

            // Per-row rounded corners: first row gets top corners, last row gets bottom
            val cardColor = ctx.themeColor(R.attr.ptCard)
            val accent = ctx.themeColor(R.attr.ptAccent)
            // Blend 5% accent over card color (solid, no transparency)
            val alpha = 0.10f
            val selectedColor = android.graphics.Color.rgb(
                ((android.graphics.Color.red(accent) * alpha + android.graphics.Color.red(cardColor) * (1 - alpha))).toInt(),
                ((android.graphics.Color.green(accent) * alpha + android.graphics.Color.green(cardColor) * (1 - alpha))).toInt(),
                ((android.graphics.Color.blue(accent) * alpha + android.graphics.Color.blue(cardColor) * (1 - alpha))).toInt()
            )
            val fillColor = if (isSelected && !isEditMode) selectedColor else cardColor
            val strokeColor = ctx.themeColor(R.attr.ptDivider)

            val topRadius = if (position == 0) radius else 0f
            val bottomRadius = if (position == count - 1) radius else 0f

            holder.itemView.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(fillColor)
                cornerRadii = floatArrayOf(
                    topRadius, topRadius,     // top-left
                    topRadius, topRadius,     // top-right
                    bottomRadius, bottomRadius, // bottom-right
                    bottomRadius, bottomRadius  // bottom-left
                )
                setStroke((1 * dp).toInt(), strokeColor)
            }

            if (isEditMode) {
                holder.radio.visibility = View.GONE
                holder.dragHandle.visibility = View.VISIBLE
                holder.btnDelete.visibility = View.VISIBLE

                holder.dragHandle.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        itemTouchHelper?.startDrag(holder)
                    }
                    false
                }

                holder.btnDelete.setOnClickListener {
                    deleteItemById(entry.id)
                }

                holder.itemView.setOnClickListener {
                    openEditSheet(entry.id)
                }
            } else {
                holder.radio.visibility = View.VISIBLE
                holder.dragHandle.visibility = View.GONE
                holder.btnDelete.visibility = View.GONE
                holder.dragHandle.setOnTouchListener(null)
                holder.btnDelete.setOnClickListener(null)

                holder.itemView.setOnClickListener {
                    val e = workingList.firstOrNull { it.id == entry.id }
                        ?: return@setOnClickListener
                    selectedId = e.id
                    prefs.setSelectedRegionIdForDisplay(activeDisplayId, e.id)
                    if (!isLive) {
                        gameDisplay?.let { d -> CaptureBackendResolver.activeOverlayUi?.showRegionOverlay(d, e) }
                    }
                    onSaved?.invoke()
                    submitList()
                }
            }
        }
    }

    companion object {
        const val TAG = "RegionPickerSheet"
    }
}
