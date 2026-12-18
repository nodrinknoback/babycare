package com.zero.components.touch

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.recyclerview.widget.RecyclerView
import com.zero.components.R
import kotlin.math.abs

/**
 * 横向可滑内容嵌在纵向滚动容器（NestedScrollView、底部面板）里时的手势仲裁：「touchSlop + 方向锁定」。
 *
 * - RecyclerView：[attachTo]，通过 OnItemTouchListener 旁听事件，不占用业务的 OnTouchListener。
 * - 其他可横滑的 View：普通 View 拿不到发给子 View 的事件，需要在自己的 dispatchTouchEvent 里把事件交给
 *   [DirectionLock]；chip 行直接用已经接好的 [DirectionLockHorizontalScrollView]。
 *
 * 规则见 docs/tech/horizontal-nested-scroll-conflict.md：按下先请求父级不拦截；超过 touchSlop 只判定一次方向，
 * 横向（|dx| ≥ 0.8|dy| 且还能往该方向滚）锁给子 View，纵向锁给父容器，直到抬手。
 */
object HorizontalNestedScrollTouchDelegate {

    fun attachTo(recyclerView: RecyclerView) {
        // 监听挂在 View tag 上随视图同生共死，避免 WeakHashMap 中值强引用键导致无法回收。
        (recyclerView.getTag(R.id.horizontal_nested_scroll_listener) as? RecyclerView.OnItemTouchListener)
            ?.let(recyclerView::removeOnItemTouchListener)

        val lock = DirectionLock(recyclerView)
        val listener = object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, event: MotionEvent): Boolean {
                lock.onTouchEvent(event)
                return false
            }

            override fun onTouchEvent(rv: RecyclerView, event: MotionEvent) {
                lock.onTouchEvent(event)
            }
        }
        recyclerView.setTag(R.id.horizontal_nested_scroll_listener, listener)
        recyclerView.addOnItemTouchListener(listener)
    }

    /**
     * 一个可横滑 View 的方向锁。宿主在收到每个触摸事件时调用 [onTouchEvent]（坐标在宿主自身坐标系内），
     * 锁成纵向后宿主不应再开始横向拖动，见 [isVerticalLocked]。
     */
    class DirectionLock(private val target: View) {
        private val touchSlop = ViewConfiguration.get(target.context).scaledTouchSlop
        private var activePointerId = INVALID_POINTER_ID
        private var downX = 0f
        private var downY = 0f
        private var direction = Direction.UNDECIDED

        /** 这次手势已判定为纵向：宿主应放弃横向拖动，让父容器接管。 */
        val isVerticalLocked: Boolean get() = direction == Direction.VERTICAL

        fun onTouchEvent(event: MotionEvent) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activePointerId = event.getPointerId(0)
                    downX = event.x
                    downY = event.y
                    direction = Direction.UNDECIDED
                    disallowParentIntercept(true)
                }
                MotionEvent.ACTION_MOVE -> handleMove(event)
                MotionEvent.ACTION_POINTER_UP -> handlePointerUp(event)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    direction = Direction.UNDECIDED
                    activePointerId = INVALID_POINTER_ID
                    disallowParentIntercept(false)
                }
            }
        }

        private fun handleMove(event: MotionEvent) {
            val pointerIndex = event.findPointerIndex(activePointerId)
            if (pointerIndex < 0) return
            when (direction) {
                Direction.HORIZONTAL -> {
                    disallowParentIntercept(true)
                    return
                }
                Direction.VERTICAL -> {
                    disallowParentIntercept(false)
                    return
                }
                Direction.UNDECIDED -> Unit
            }

            val deltaX = event.getX(pointerIndex) - downX
            val deltaY = event.getY(pointerIndex) - downY
            val absDx = abs(deltaX)
            val absDy = abs(deltaY)
            if (absDx < touchSlop && absDy < touchSlop) {
                disallowParentIntercept(true)
                return
            }

            val horizontalIntent = absDx > touchSlop && absDx >= absDy * HORIZONTAL_INTENT_RATIO
            if (horizontalIntent && canScrollForDrag(deltaX)) {
                // 横向意图成立后锁给子 View，后续 dy 抖动不会让父级抢走手势。
                direction = Direction.HORIZONTAL
                disallowParentIntercept(true)
                return
            }
            if (absDy > touchSlop) {
                // 纵向意图明确时释放父级，从横滑区域起手也能自然滚动整页。
                direction = Direction.VERTICAL
                disallowParentIntercept(false)
            } else {
                disallowParentIntercept(true)
            }
        }

        private fun handlePointerUp(event: MotionEvent) {
            val liftedPointerId = event.getPointerId(event.actionIndex)
            if (liftedPointerId != activePointerId) return
            val nextPointerIndex = if (event.actionIndex == 0) 1 else 0
            if (nextPointerIndex >= event.pointerCount) return
            activePointerId = event.getPointerId(nextPointerIndex)
            downX = event.getX(nextPointerIndex)
            downY = event.getY(nextPointerIndex)
            direction = Direction.UNDECIDED
            disallowParentIntercept(true)
        }

        /** 只在还能往拖动方向滚时才锁横向，滚到边界时不把父级锁死。 */
        private fun canScrollForDrag(deltaX: Float): Boolean {
            if (deltaX == 0f) return target.canScrollHorizontally(-1) || target.canScrollHorizontally(1)
            return target.canScrollHorizontally(if (deltaX > 0f) -1 else 1)
        }

        private fun disallowParentIntercept(disallow: Boolean) {
            target.parent?.requestDisallowInterceptTouchEvent(disallow)
        }
    }

    private enum class Direction {
        UNDECIDED,
        HORIZONTAL,
        VERTICAL
    }

    private const val INVALID_POINTER_ID = -1
    private const val HORIZONTAL_INTENT_RATIO = 0.8f
}
