package com.ivinova.palisade

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.PanZoomController
import org.mozilla.geckoview.PanZoomController.InputResultDetail

/**
 * A GeckoView that learns, for every touch, whether a pull down would go past the top of what you're touching,
 * the way Chrome and Brave decide on pull-to-refresh. Gecko knows what the page does with the touch:
 *  - the page, or the scrolling box under your finger, can still scroll up → it scrolls, no refresh;
 *  - the page handles the touch itself (maps, drawing, sliders, swipeable panels) → it keeps the swipe;
 *  - the page turned pull-to-refresh off with CSS (overscroll-behavior) → no refresh.
 */
class PullGeckoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : GeckoView(context, attrs) {
    private var touch = 0

    /** Whether the current touch may start pull-to-refresh: null until Gecko has answered for it. */
    var pullAllowed: Boolean? = null
        private set

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return super.onTouchEvent(event)
        val id = ++touch
        pullAllowed = null
        onTouchEventForDetailResult(event).accept { d -> if (id == touch && d != null) pullAllowed = canOverscrollTop(d) }
        return true
    }

    private fun canOverscrollTop(d: InputResultDetail): Boolean {
        val r = d.handledResult()
        val webPageTakesIt = r == PanZoomController.INPUT_RESULT_HANDLED_CONTENT || r == PanZoomController.INPUT_RESULT_IGNORED
        val canScrollUp = d.scrollableDirections() and PanZoomController.SCROLLABLE_FLAG_TOP != 0
        val mayOverscroll = d.overscrollDirections() and PanZoomController.OVERSCROLL_FLAG_VERTICAL != 0
        return !webPageTakesIt && !canScrollUp && mayOverscroll
    }
}

/**
 * Lets [PullGeckoView] decide when a pull starts. The layout sees a touch's first event before Gecko does, so
 * it's told "may pull" for that event only: it then notes where the finger went down, and waits for Gecko's
 * answer before taking over a move.
 */
class PullRefreshLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    SwipeRefreshLayout(context, attrs) {
    /** True while the layout looks at a touch's first event. */
    var touchStarting = false
        private set

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        touchStarting = ev.actionMasked == MotionEvent.ACTION_DOWN
        try {
            return super.onInterceptTouchEvent(ev)
        } finally {
            touchStarting = false
        }
    }
}
