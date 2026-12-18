package com.zero.babycare.home.record

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.viewbinding.ViewBinding
import com.google.android.material.button.MaterialButton
import com.zero.babycare.R
import com.zero.components.base.BaseFragment
import com.zero.components.base.NightDimmingController

/**
 * 计时页（喂奶、睡眠、活动）的基类：接入深夜护眼调光 [NightDimmingController]。
 *
 * 约定底部两个按钮的 id 为 btnPrimary / btnSecondary：调光时主按钮换暖琥珀，两个一起放大。
 * 页面里自己创建的控件和图标要用 View 的 Context，不用 requireContext()，否则浅色模式下调光页会混进浅色控件。
 */
abstract class TimerPageFragment<VB : ViewBinding> : BaseFragment<VB>() {

    private val nightDimming = NightDimmingController(this, ::captureNightRecreateState)

    /** 调光切换重建 View 前暂存未保存的表单草稿和弹窗状态；子类按需覆盖。 */
    protected open fun captureNightRecreateState(): Bundle? = null

    /** 取出调光切换重建 View 前暂存的状态（仅消费一次）。 */
    protected fun consumeNightRecreateState(): Bundle? = nightDimming.consumeRecreateState()

    override fun onGetLayoutInflater(savedInstanceState: Bundle?): LayoutInflater =
        nightDimming.wrapInflater(super.onGetLayoutInflater(savedInstanceState))

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        nightDimming.decorate(view, view.findViewById<MaterialButton>(R.id.btnPrimary), view.findViewById<MaterialButton>(R.id.btnSecondary))
        super.onViewCreated(view, savedInstanceState)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        nightDimming.onHiddenChanged(hidden)
    }

    override fun onDestroyView() {
        nightDimming.onDestroyView()
        super.onDestroyView()
    }
}
