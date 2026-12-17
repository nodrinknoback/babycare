package com.zero.babycare.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import com.zero.babycare.databinding.SheetUnitsBinding
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet

/**
 * 单位面板：奶量 ml / oz、体重 kg / lb、身高 cm / in 三行分段控件，点哪段立刻生效，没有「确定」。
 * 设置页一行「ml · kg · cm ›」打开它；保存经 [SettingsViewModel]，面板不直接写存储。
 */
class UnitsSheet : BabyCareSheet() {

    private class Spec(
        val state: SettingsUiState,
        val onFeeding: (FeedingUnit) -> Unit,
        val onWeight: (WeightUnit) -> Unit,
        val onHeight: (HeightUnit) -> Unit
    )

    private var spec: Spec? = null

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val binding = SheetUnitsBinding.inflate(inflater, container, false)
        val spec = spec ?: return binding.root
        val context = binding.root.context
        ViewCompat.setAccessibilityHeading(binding.tvUnitsTitle, true)
        bindSegments(binding.segUnitFeeding, FeedingUnit.entries, spec.state.feedingUnit, { context.getString(it.labelResId) },
            binding.tvUnitFeeding.text, spec.onFeeding)
        bindSegments(binding.segUnitWeight, WeightUnit.entries, spec.state.weightUnit, { context.getString(it.labelResId) },
            binding.tvUnitWeight.text, spec.onWeight)
        bindSegments(binding.segUnitHeight, HeightUnit.entries, spec.state.heightUnit, { context.getString(it.labelResId) },
            binding.tvUnitHeight.text, spec.onHeight)
        return binding.root
    }

    private fun <T> bindSegments(
        view: com.zero.components.widget.SegmentedControlView,
        options: List<T>,
        selected: T,
        label: (T) -> CharSequence,
        name: CharSequence,
        onSelected: (T) -> Unit
    ) {
        view.setSegments(options.map(label))
        view.setSelectedIndex(options.indexOf(selected).coerceAtLeast(0), animate = false)
        view.contentDescription = name
        view.onSegmentSelected = { index -> options.getOrNull(index)?.let(onSelected) }
    }

    companion object {
        fun show(
            context: Context,
            state: SettingsUiState,
            onFeeding: (FeedingUnit) -> Unit,
            onWeight: (WeightUnit) -> Unit,
            onHeight: (HeightUnit) -> Unit
        ): BabyCareDialogHandle {
            val sheet = UnitsSheet()
            sheet.spec = Spec(state, onFeeding, onWeight, onHeight)
            sheet.showIn(context)
            return sheet
        }
    }
}
