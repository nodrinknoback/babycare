package com.zero.components.widget

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.ViewCompat
import androidx.core.view.doOnLayout
import androidx.core.view.updatePaddingRelative
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import kotlin.math.roundToInt
import com.zero.components.base.applyStatusBarPadding
import com.zero.components.databinding.LayoutBaseToolBarBinding

/**
 * 通用工具栏组件
 * 
 * ## 结构
 * ```
 * [左侧按钮] [     标题     ] [右侧操作区]
 * ```
 * 
 * ## 左侧按钮
 * - 返回按钮（默认显示）：showBackButton()
 * - 菜单按钮：showMenuButton()
 * - 隐藏左侧按钮：hideLeftButton()
 * - 身份标题：首页可用 showIdentityTitle() 显示宝宝身份入口
 * 
 * ## 右侧操作区
 * - 多动作列表：setActions()
 * - 隐藏右侧按钮：hideAction()
 * 
 * ## 使用示例
 * ```kotlin
 * // 简单页面：返回 + 标题
 * toolbar.title = "页面标题"
 * toolbar.showBackButton { finish() }
 * 
 * // 首页：菜单 + 标题 + 文字按钮
 * toolbar.title = "首页"
 * toolbar.showMenuButton { openDrawer() }
 * toolbar.setActions(listOf(ToolbarAction(text = "编辑"))) { /* 编辑操作 */ }
 *
 * // 首页身份：头像 + 宝宝名 + 下拉箭头
 * toolbar.showIdentityTitle("Momo", "4个月5天") { /* 打开抽屉 */ }
 * 
 * // 编辑页：返回 + 标题 + 保存（单动作也使用列表）
 * toolbar.title = "编辑信息"
 * toolbar.showBackButton { onBackPressed() }
 * toolbar.setActions(listOf(ToolbarAction(text = "保存"))) { save() }
 *
 * // 二级页面大标题：大标题放在滚动内容最上方（Widget.BabyCare.LargeTitle），滚走后顶栏显示小标题
 * toolbar.title = "设置"
 * toolbar.bindLargeTitle(binding.tvLargeTitle, binding.recyclerView)
 * ```
 */
class BaseToolbar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ConstraintLayout(context, attrs, defStyleAttr) {

    private val binding = LayoutBaseToolBarBinding.inflate(LayoutInflater.from(context), this)
    private var onMultiActionClick: ((ToolbarAction) -> Unit)? = null
    private val titleBasePaddingStart = binding.tvTitle.paddingStart
    private val titleBasePaddingEnd = binding.tvTitle.paddingEnd
    private var onLeftActionClick: ((ToolbarAction) -> Unit)? = null

    // 右侧多动作列表适配器，统一走 baby_recyclerview 体系
    private val actionAdapter = ToolbarActionAdapter { action ->
        onMultiActionClick?.invoke(action)
    }
    private val leftActionAdapter = ToolbarLeftActionAdapter { action ->
        onLeftActionClick?.invoke(action)
    }

    private var largeTitle: LargeTitleState? = null

    /** 标题文字；大标题模式下同时写入绑定的大标题。 */
    var title: String?
        get() = binding.tvTitle.text.toString()
        set(value) {
            showCenteredTitle()
            binding.tvTitle.text = value
            (largeTitle?.titleView as? TextView)?.text = value
        }

    init {
        // 设置默认背景
        if (background == null) {
            setBackgroundResource(R.drawable.bg_toolbar)
        }
        // Edge-to-edge：顶栏都在页面最上方，背景延伸到状态栏下面，内容从状态栏下方开始。
        applyStatusBarPadding()

        // 初始化左侧动作列表，统一使用 RecyclerView
        binding.rvLeftActions.apply {
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            adapter = leftActionAdapter
            itemAnimator = null
        }

        // 解析自定义属性
        attrs?.let {
            val typedArray = context.obtainStyledAttributes(it, R.styleable.BaseToolbar)
            
            // 标题
            typedArray.getString(R.styleable.BaseToolbar_toolbarTitle)?.let { title ->
                this.title = title
            }
            
            // 左侧按钮类型
            val leftButtonType = typedArray.getInt(R.styleable.BaseToolbar_leftButtonType, 0)
            when (leftButtonType) {
                0 -> { /* back - 默认 */ showBackButton() }
                1 -> { /* menu */ showMenuButton() }
                2 -> { /* none */ hideLeftButton() }
            }
            
            typedArray.recycle()
        }

        // 初始化右侧多动作列表，避免在调用时重复配置
        binding.rvActions.apply {
            layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            adapter = actionAdapter
            itemAnimator = null
        }
        requestTitleInsetsUpdate()
    }

    // ==================== 左侧按钮 ====================

    /**
     * 显示返回按钮
     */
    fun showBackButton(listener: (() -> Unit)? = null) {
        val action = ToolbarAction(
            iconRes = com.zero.common.R.drawable.ic_sym_chevron_left,
            contentDescription = context.getString(com.zero.common.R.string.back)
        )
        setLeftActions(listOf(action)) { listener?.invoke() }
        requestTitleInsetsUpdate()
    }

    /**
     * 显示菜单按钮
     */
    fun showMenuButton(listener: (() -> Unit)? = null) {
        val action = ToolbarAction(
            iconRes = com.zero.common.R.drawable.ic_sym_menu,
            contentDescription = context.getString(com.zero.common.R.string.menu)
        )
        setLeftActions(listOf(action)) { listener?.invoke() }
        requestTitleInsetsUpdate()
    }

    /**
     * 隐藏左侧按钮
     */
    fun hideLeftButton() {
        showCenteredTitle()
        binding.rvLeftActions.visibility = View.GONE
        onLeftActionClick = null
        leftActionAdapter.submitList(emptyList())
        requestTitleInsetsUpdate()
    }

    /**
     * 显示首页身份入口：头像（名字的最后一个字或首字母）+ 宝宝名字 + 一行副标题（月龄）。
     *
     * 身份入口不参与普通页面的居中标题计算；切换回返回 / 菜单按钮时，
     * setLeftActions()/hideLeftButton() 会恢复标准居中标题模式。
     *
     * @param actionLabel 读屏朗读的点按动作（如「打开菜单」），为 null 时用系统默认的「点按两次即可激活」
     * @param showAvatar 为 false 时只显示名字和副标题（抽屉常驻时头像不再承担「打开抽屉」）
     */
    fun showIdentityTitle(
        title: CharSequence,
        subtitle: CharSequence? = null,
        actionLabel: CharSequence? = null,
        showAvatar: Boolean = true,
        listener: (() -> Unit)? = null
    ) {
        binding.tvIdentityTitle.text = title
        binding.tvIdentitySubtitle.text = subtitle
        binding.tvIdentitySubtitle.visibility = if (subtitle.isNullOrEmpty()) View.GONE else View.VISIBLE
        binding.avIdentity.setName(title.toString())
        binding.avIdentity.visibility = if (showAvatar) View.VISIBLE else View.GONE
        binding.tvTitle.visibility = View.GONE
        binding.llIdentityTitle.visibility = View.VISIBLE
        binding.rvLeftActions.visibility = View.GONE
        onLeftActionClick = null
        leftActionAdapter.submitList(emptyList())

        if (listener != null) {
            binding.llIdentityTitle.setOnClickListener { listener.invoke() }
        } else {
            binding.llIdentityTitle.setOnClickListener(null)
        }
        binding.llIdentityTitle.isClickable = listener != null
        binding.llIdentityTitle.isFocusable = listener != null
        // 名字和月龄合成一个读屏焦点，动作名说明点了会发生什么。
        binding.llIdentityTitle.contentDescription = if (subtitle.isNullOrEmpty()) title
            else context.getString(com.zero.common.R.string.accessibility_pair_format, title, subtitle)
        if (listener != null && actionLabel != null) {
            ViewCompat.replaceAccessibilityAction(binding.llIdentityTitle,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK, actionLabel) { _, _ ->
                listener.invoke()
                true
            }
        } else {
            // 常驻侧栏下身份区不可点，清理残留的读屏点击动作，避免播报“点按两次即可打开菜单”。
            ViewCompat.removeAccessibilityAction(
                binding.llIdentityTitle,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK.id
            )
        }
        requestTitleInsetsUpdate()
    }

    /**
     * 设置返回按钮点击事件
     */
    fun setOnBackListener(listener: () -> Unit) {
        onLeftActionClick = { action ->
            if (action.iconRes == com.zero.common.R.drawable.ic_sym_chevron_left) {
                listener()
            }
        }
    }

    // ==================== 右侧操作区 ====================

    /**
     * 设置右侧多动作列表（支持图标/文字/图标+文字）
     */
    fun setActions(actions: List<ToolbarAction>, listener: ((ToolbarAction) -> Unit)? = null) {
        // 为空时直接隐藏右侧区域，避免空占位
        if (actions.isEmpty()) {
            hideAction()
            return
        }
        onMultiActionClick = listener
        binding.rvActions.visibility = View.VISIBLE
        // 列表提交完成并测量后再重算标题对称留白，避免旧宽度导致标题偏心。
        actionAdapter.submitList(actions) { requestTitleInsetsUpdate() }
    }

    /**
     * 隐藏右侧操作区
     */
    fun hideAction() {
        binding.rvActions.visibility = View.GONE
        requestTitleInsetsUpdate()
    }

    private fun setLeftActions(
        actions: List<ToolbarAction>,
        listener: ((ToolbarAction) -> Unit)? = null
    ) {
        if (actions.isEmpty()) {
            hideLeftButton()
            return
        }
        showCenteredTitle()
        onLeftActionClick = listener
        binding.rvLeftActions.visibility = View.VISIBLE
        leftActionAdapter.submitList(actions) { requestTitleInsetsUpdate() }
    }

    private fun showCenteredTitle() {
        binding.llIdentityTitle.visibility = View.GONE
        binding.llIdentityTitle.setOnClickListener(null)
        binding.llIdentityTitle.isClickable = false
        binding.llIdentityTitle.isFocusable = false
        binding.tvTitle.visibility = View.VISIBLE
    }

    private fun requestTitleInsetsUpdate() {
        doOnLayout {
            updateTitleInsets()
        }
    }

    private fun updateTitleInsets() {
        if (binding.tvTitle.visibility != View.VISIBLE) return

        // 为了保证标题视觉居中，用左右区域的最大宽度做对称内边距
        val leftWidth = if (binding.rvLeftActions.visibility == View.VISIBLE) {
            binding.rvLeftActions.width
        } else {
            0
        }
        val rightWidth = if (binding.rvActions.visibility == View.VISIBLE) {
            binding.llRightActions.width
        } else {
            0
        }
        val reserved = maxOf(leftWidth, rightWidth)
        binding.tvTitle.updatePaddingRelative(
            start = titleBasePaddingStart + reserved,
            end = titleBasePaddingEnd + reserved
        )
    }

    // ==================== 大标题模式 ====================

    /**
     * 大标题模式（二级页面）：大标题跟随内容滚动，滚走后顶栏淡入小标题、88% 卡片底色和底部 16dp 渐隐。
     *
     * 进度按滚动距离 / 大标题高度计算，所以大标题必须是滚动内容的第一项。
     * 渐隐画在父容器的 overlay 上：不占布局、不拦截触摸，只盖住滚到顶栏下方的那一小段内容。
     *
     * @param largeTitle 滚动内容最上方的大标题（Widget.BabyCare.LargeTitle）；是 TextView 时由 [title] 同步文字
     * @param scrollingView 页面滚动容器：RecyclerView 用滚动偏移，其他容器用 scrollY
     */
    fun bindLargeTitle(largeTitle: View, scrollingView: View) {
        unbindLargeTitle()
        val state = LargeTitleState(largeTitle, scrollingView)
        this.largeTitle = state
        ViewCompat.setAccessibilityHeading(largeTitle, true)
        (largeTitle as? TextView)?.let { tv ->
            if (binding.tvTitle.text.isNullOrEmpty()) binding.tvTitle.text = tv.text else tv.text = binding.tvTitle.text
        }
        background = state.barDrawable
        if (isAttachedToWindow) state.attach()
        state.update(force = true)
    }

    /** 退出大标题模式，恢复普通顶栏。 */
    fun unbindLargeTitle() {
        val state = largeTitle ?: return
        state.detach()
        largeTitle = null
        binding.tvTitle.alpha = 1f
        binding.tvTitle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        setBackgroundResource(R.drawable.bg_toolbar)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        largeTitle?.attach()
    }

    override fun onDetachedFromWindow() {
        largeTitle?.detach()
        super.onDetachedFromWindow()
    }

    private inner class LargeTitleState(val titleView: View, val scrollingView: View) {
        private val barColor = context.getThemeColor(com.zero.common.R.attr.colorSurface)
        val barDrawable = ColorDrawable(barColor)
        private val fade = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(barColor, barColor and 0x00FFFFFF)
        )
        private val fadeHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.toolbar_fade_height)
        private var progress = -1f
        private var overlayHost: ViewGroup? = null
        private var observedTree: ViewTreeObserver? = null
        private val scrollListener = ViewTreeObserver.OnScrollChangedListener { update() }
        private val layoutListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }

        fun attach() {
            if (overlayHost != null) return
            observedTree = viewTreeObserver.also { it.addOnScrollChangedListener(scrollListener) }
            scrollingView.addOnLayoutChangeListener(layoutListener)
            addOnLayoutChangeListener(layoutListener)
            overlayHost = (parent as? ViewGroup)?.also { it.overlay.add(fade) }
            update(force = true)
        }

        fun detach() {
            observedTree?.takeIf { it.isAlive }?.removeOnScrollChangedListener(scrollListener)
            observedTree = null
            scrollingView.removeOnLayoutChangeListener(layoutListener)
            removeOnLayoutChangeListener(layoutListener)
            overlayHost?.overlay?.remove(fade)
            overlayHost = null
        }

        fun update(force: Boolean = false) {
            fade.setBounds(left, bottom, right, bottom + fadeHeight)
            val offset = when (scrollingView) {
                is RecyclerView -> scrollingView.computeVerticalScrollOffset()
                else -> scrollingView.scrollY
            }
            val titleHeight = titleView.height
            val newProgress = when {
                titleHeight > 0 -> (offset.toFloat() / titleHeight).coerceIn(0f, 1f)
                offset > 0 -> 1f
                else -> 0f
            }
            if (!force && newProgress == progress) return
            progress = newProgress
            // 小标题在大标题滚走一半后才淡入，避免两个标题同时清晰可见。
            val titleAlpha = ((newProgress - TITLE_FADE_START) / (1f - TITLE_FADE_START)).coerceIn(0f, 1f)
            binding.tvTitle.alpha = titleAlpha
            // 大标题还在时小标题不给读屏，避免同一标题读两遍。
            binding.tvTitle.importantForAccessibility = if (titleAlpha > 0f) {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val barAlpha = (newProgress * BAR_ALPHA * 255).roundToInt()
            barDrawable.alpha = barAlpha
            fade.alpha = barAlpha
        }
    }

    private companion object {
        /** 收起后顶栏底色的不透明度（白色 / #1C1C1E 的 88%）。 */
        const val BAR_ALPHA = 0.88f
        const val TITLE_FADE_START = 0.5f
    }
}
