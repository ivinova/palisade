package com.ivinova.palisade

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible

/**
 * The new tab page: Palisade wordmark, a search box and your bookmarks as tiles. It's shown over the
 * page whenever a tab is empty (new tab, app start, or "Home" in the menu). Tap a tile to open it,
 * long-press for more options. Private tabs get a purple version that says what private means.
 */
class Home(
    private val act: Activity,
    private val db: Db,
    private val onSearch: () -> Unit,
    private val onOpen: (Db.Entry) -> Unit,
    private val onLongPress: (Db.Entry) -> Unit,
    /** One line about ad blocking, e.g. "Ads and trackers blocked by uBlock Origin". */
    private val status: () -> String,
) {
    val view: ScrollView = act.findViewById(R.id.home)
    private val grid: GridLayout = act.findViewById(R.id.homeGrid)
    private val empty: TextView = act.findViewById(R.id.homeEmpty)
    private val label: TextView = act.findViewById(R.id.homeLabel)
    private val title: TextView = act.findViewById(R.id.homeTitle)
    private val subtitle: TextView = act.findViewById(R.id.homeSubtitle)
    private val search: LinearLayout = act.findViewById(R.id.homeSearch)
    private val searchText: TextView = act.findViewById(R.id.homeSearchText)
    private val searchIcon: ImageView = act.findViewById(R.id.homeSearchIcon)

    private val icons = Favicons(act)
    private var items: List<Db.Entry> = emptyList()
    private val dp = act.resources.displayMetrics.density

    /** Private tabs also show private bookmarks. */
    private var private = false

    init {
        search.setOnClickListener { onSearch() }
    }

    fun hasBookmarks(private: Boolean) = db.bookmarks(private = private).isNotEmpty()

    fun show(on: Boolean, private: Boolean) {
        val switched = private != this.private
        this.private = private
        if (on && (switched || !view.isVisible)) {
            style()
            refresh()
        }
        view.isVisible = on
    }

    /** Space to keep clear at the bottom (the toolbar floats over the page there). */
    fun setBottomInset(px: Int) {
        val c = view.getChildAt(0)
        c.setPadding(c.paddingLeft, c.paddingTop, c.paddingRight, (24 * dp).toInt() + px)
    }

    /** Space to keep clear at the top (when the toolbar is at the top). */
    fun setTopInset(px: Int) {
        view.setPadding(0, px, 0, 0)
    }

    /** Re-reads the bookmarks (call after they may have changed). */
    fun refresh() {
        items = db.bookmarks(private = private)
        subtitle.text = if (private) "Private tab: no history is saved, and cookies are cleared when you close it."
            else status()
        grid.removeAllViews()
        items.forEach { grid.addView(tile(it)) }
        label.isVisible = items.isNotEmpty()
        grid.isVisible = items.isNotEmpty()
        empty.isVisible = items.isEmpty()
    }

    private fun style() {
        val c = { id: Int -> ContextCompat.getColor(act, id) }
        val on = if (private) Color.WHITE else c(R.color.palisade_on)
        val muted = if (private) 0xB3FFFFFF.toInt() else c(R.color.palisade_muted)
        view.setBackgroundColor(if (private) c(R.color.palisade_private_bg) else c(R.color.palisade_bg))
        title.setTextColor(on)
        title.text = if (private) "Private tab" else "Palisade"
        subtitle.setTextColor(muted)
        label.setTextColor(muted)
        empty.setTextColor(muted)
        searchText.setTextColor(muted)
        searchIcon.imageTintList = ColorStateList.valueOf(muted)
        search.background.mutate().setTint(if (private) c(R.color.palisade_private_field) else c(R.color.palisade_field))
    }

    /**
     * A Brave-style tile: the site's own icon on a rounded square, the name underneath. Until the icon
     * has loaded (or if the site has none) the square shows the site's first letter in a colour.
     */
    private fun tile(e: Db.Entry): View {
        val name = e.title.ifBlank { host(e.url) }
        val cell = (act.resources.displayMetrics.widthPixels - 40 * dp) / 4
        val square = FrameLayout(act).apply {
            background = GradientDrawable().apply {
                cornerRadius = 16 * dp
                setColor(colorFor(host(e.url)))
            }
            elevation = 2 * dp
        }
        val letter = TextView(act).apply {
            gravity = Gravity.CENTER
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            text = (host(e.url).firstOrNull() ?: '•').uppercaseChar().toString()
        }
        val icon = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER; isVisible = false }
        square.addView(letter, FrameLayout.LayoutParams(-1, -1))
        square.addView(icon, FrameLayout.LayoutParams((32 * dp).toInt(), (32 * dp).toInt(), Gravity.CENTER))
        icons.load(e.url) { bmp ->
            icon.setImageBitmap(bmp)
            icon.isVisible = true
            letter.isVisible = false
            (square.background as GradientDrawable).setColor(
                if (private) ContextCompat.getColor(act, R.color.palisade_private_field) else ContextCompat.getColor(act, R.color.palisade_surface))
        }
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
            layoutParams = GridLayout.LayoutParams().apply { width = cell.toInt() }
            isClickable = true
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { onOpen(e) }
            setOnLongClickListener { onLongPress(e); true }
            addView(square, LinearLayout.LayoutParams((56 * dp).toInt(), (56 * dp).toInt()).apply {
                setMargins((2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt(), (2 * dp).toInt())
            })
            addView(TextView(act).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(if (private) Color.WHITE else ContextCompat.getColor(act, R.color.palisade_on))
                text = if (e.private) "🕶 $name" else name
                setPadding(0, (6 * dp).toInt(), 0, 0)
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun host(url: String) = (runCatching { Uri.parse(url).host }.getOrNull() ?: url).removePrefix("www.")

    private fun colorFor(key: String): Int {
        val palette = intArrayOf(
            0xFF3E7BFA.toInt(), 0xFF0E9F8E.toInt(), 0xFFE5484D.toInt(), 0xFF7C3AED.toInt(),
            0xFFF59E0B.toInt(), 0xFF2563EB.toInt(), 0xFFDB2777.toInt(), 0xFF059669.toInt(),
        )
        return palette[(key.hashCode() and 0x7fffffff) % palette.size]
    }
}
