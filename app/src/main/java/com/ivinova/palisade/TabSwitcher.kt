package com.ivinova.palisade

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar

/**
 * Full-screen tab switcher: your tabs as a grid of cards, with "Tabs" and "Private" at the top.
 * Tap a card to switch to it, tap ✕ or swipe it sideways to close it, + opens a new tab.
 */
class TabSwitcher(
    private val act: Activity,
    private val tabs: () -> List<Tab>,
    private val current: () -> Tab?,
    private val onSelect: (Tab) -> Unit,
    private val onClose: (Tab) -> Unit,
    /** Reopens the tab closed last (the Undo after closing one). */
    private val onReopen: () -> Unit,
    private val onNew: (private: Boolean) -> Unit,
    /** Asks for the password (if the app lock is on) before the private tabs are shown. */
    private val unlockPrivate: (then: () -> Unit) -> Unit,
    /** Site icons for the card headers. Not used for private tabs, so they leave no icon files behind. */
    private val icons: Favicons,
) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private fun color(id: Int) = ContextCompat.getColor(act, id)

    private var showPrivate = current()?.private == true
    private var shown: List<Tab> = emptyList()
    private val dialog = Dialog(act, R.style.Theme_Palisade_TabSwitcher)
    private val root = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val normalBtn = segment("Tabs")
    private val privateBtn = segment("Private")
    private val emptyText = TextView(act).apply {
        gravity = Gravity.CENTER
        textSize = 14f
        setPadding(px(32), px(32), px(32), px(32))
    }
    private val list = RecyclerView(act)
    private val middle = FrameLayout(act)
    private val closeAll = textButton("Close all")
    private val done = textButton("Done")
    private val add = ImageView(act)

    private val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(card()) {}
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = bind(holder.itemView, shown[position])
    }

    fun show() {
        val toggle = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(4), px(4), px(4), px(4))
            background = GradientDrawable().apply { cornerRadius = px(22).toFloat(); setColor(color(R.color.palisade_field)) }
            addView(normalBtn, LinearLayout.LayoutParams(0, px(36), 1f))
            addView(privateBtn, LinearLayout.LayoutParams(0, px(36), 1f))
        }
        normalBtn.setOnClickListener { showPrivate = false; refresh() }
        privateBtn.setOnClickListener { unlockPrivate { showPrivate = true; refresh() } }
        root.addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { setMargins(px(48), px(12), px(48), px(8)) })

        list.layoutManager = GridLayoutManager(act, 2)
        list.adapter = adapter
        list.clipToPadding = false
        list.setPadding(px(8), px(4), px(8), px(8))
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false
            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                shown.getOrNull(vh.bindingAdapterPosition)?.let { close(it) } ?: refresh()
            }
        }).attachToRecyclerView(list)
        middle.apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(emptyText, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(middle, LinearLayout.LayoutParams(-1, 0, 1f))

        add.apply {
            setImageResource(R.drawable.ic_add)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "New tab"
            elevation = 6 * dp
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color(R.color.palisade_accent)) }
            setOnClickListener { dialog.dismiss(); onNew(showPrivate) }
        }
        closeAll.setOnClickListener { shown.toList().forEach { onClose(it) }; dialog.dismiss() }
        done.setOnClickListener { dialog.dismiss() }
        val bottom = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(8), px(8), px(8), px(12))
            addView(closeAll, LinearLayout.LayoutParams(0, -2, 1f))
            addView(add, LinearLayout.LayoutParams(px(52), px(52)))
            addView(done, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(bottom, LinearLayout.LayoutParams(-1, -2))

        dialog.setContentView(root)
        refresh()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        shown.indexOf(current()).takeIf { it >= 0 }?.let { list.scrollToPosition(it) }
    }

    private fun close(t: Tab) {
        val wasLastOverall = tabs().size == 1
        onClose(t)
        if (wasLastOverall) { dialog.dismiss(); return }
        refresh()
        // Private tabs can't be reopened, so they get no Undo.
        // Above the bottom row, not over it, so a late tap can't land on Done or Close all instead.
        if (!t.private) Snackbar.make(middle, "Tab closed", 5000)
            .setAction("Undo") { onReopen(); refresh() }
            .setAnchorView(add)
            .show()
    }

    @Suppress("NotifyDataSetChanged")
    private fun refresh() {
        shown = tabs().filter { it.private == showPrivate }
        adapter.notifyDataSetChanged()
        val private = showPrivate
        root.setBackgroundColor(if (private) color(R.color.palisade_private_bg) else color(R.color.palisade_bg))
        dialog.window?.statusBarColor = if (private) color(R.color.palisade_private_bg) else color(R.color.palisade_bg)
        dialog.window?.navigationBarColor = if (private) color(R.color.palisade_private_bg) else color(R.color.palisade_bg)
        val n = tabs().count { !it.private }
        val p = tabs().count { it.private }
        normalBtn.text = if (n > 0) "Tabs  $n" else "Tabs"
        privateBtn.text = if (p > 0) "Private  $p" else "Private"
        styleSegment(normalBtn, !private)
        styleSegment(privateBtn, private)
        val fg = if (private) Color.WHITE else color(R.color.palisade_on)
        closeAll.setTextColor(fg)
        // "Done" is the main action, so it's bold and in the accent color (white on purple private).
        done.setTextColor(if (private) Color.WHITE else color(R.color.palisade_accent))
        done.typeface = Typeface.DEFAULT_BOLD
        closeAll.visibility = if (shown.isEmpty()) View.INVISIBLE else View.VISIBLE
        emptyText.setTextColor(if (private) 0xB3FFFFFF.toInt() else color(R.color.palisade_muted))
        emptyText.text = if (private) "No private tabs.\nPrivate tabs keep their own history and logins, apart from your normal tabs."
            else "No open tabs."
        emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun segment(label: String) = TextView(act).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun styleSegment(v: TextView, selected: Boolean) {
        v.background = if (selected) GradientDrawable().apply {
            cornerRadius = px(18).toFloat()
            setColor(if (v === privateBtn) color(R.color.palisade_private_field) else color(R.color.palisade_surface))
        } else null
        v.setTextColor(when {
            selected && v === privateBtn -> Color.WHITE
            selected -> color(R.color.palisade_on)
            else -> color(R.color.palisade_muted)
        })
    }

    private fun textButton(label: String) = TextView(act).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = 15f
        setPadding(px(16), px(12), px(16), px(12))
        setRippleBackground()
    }

    // ---- cards

    private fun card(): View = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = RecyclerView.LayoutParams(-1, px(190)).apply { setMargins(px(6), px(6), px(6), px(6)) }
        elevation = 2 * dp
        clipToOutline = true
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(10), 0, 0, 0)
        }
        head.addView(FrameLayout(act).apply { // site icon, or a letter badge until (or unless) there is one
            addView(TextView(act).apply {
                gravity = Gravity.CENTER; textSize = 10f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.WHITE)
            }, FrameLayout.LayoutParams(-1, -1))
            addView(ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(px(18), px(18)))
        head.addView(TextView(act).apply { // title
            textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(px(8), 0, px(4), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(ImageView(act).apply { // close
            setImageResource(R.drawable.ic_close)
            contentDescription = "Close tab"
            scaleType = ImageView.ScaleType.CENTER
            setPadding(px(10), px(10), px(10), px(10))
        }, LinearLayout.LayoutParams(px(40), px(40)))
        addView(head, LinearLayout.LayoutParams(-1, px(40)))
        addView(FrameLayout(act).apply { // preview: a picture of the page, or the host name on a tinted panel
            addView(TextView(act).apply {
                gravity = Gravity.CENTER
                textSize = 15f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(px(12), px(12), px(12), px(12))
            }, FrameLayout.LayoutParams(-1, -1))
            addView(ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun bind(v: View, t: Tab) {
        val card = v as LinearLayout
        val head = card.getChildAt(0) as LinearLayout
        val badgeBox = head.getChildAt(0) as FrameLayout
        val badge = badgeBox.getChildAt(0) as TextView
        val favicon = badgeBox.getChildAt(1) as ImageView
        val title = head.getChildAt(1) as TextView
        val closeBtn = head.getChildAt(2) as ImageView
        val previewBox = card.getChildAt(1) as FrameLayout
        val preview = previewBox.getChildAt(0) as TextView
        val shot = previewBox.getChildAt(1) as ImageView
        card.tag = t
        val host = host(t.url)
        val private = t.private
        val selected = t === current()
        val fg = if (private) Color.WHITE else color(R.color.palisade_on)
        card.background = GradientDrawable().apply {
            cornerRadius = 14 * dp
            setColor(if (private) color(R.color.palisade_private_surface) else color(R.color.palisade_surface))
            if (selected) setStroke(px(2), color(R.color.palisade_accent))
        }
        badge.text = (host.firstOrNull() ?: '+').uppercaseChar().toString()
        badge.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colorFor(host)) }
        title.text = t.title.ifEmpty { host.ifEmpty { "New tab" } }
        title.setTextColor(fg)
        title.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        closeBtn.imageTintList = ColorStateList.valueOf(fg)
        closeBtn.setOnClickListener { close(t) }
        preview.text = host.ifEmpty { "New tab" }
        preview.setTextColor(if (private) 0xB3FFFFFF.toInt() else color(R.color.palisade_muted))
        preview.background = GradientDrawable().apply {
            setColor((colorFor(host) and 0x00FFFFFF) or 0x22000000)
        }
        // The page picture (taken when you last opened the switcher from that tab) covers the host name.
        shot.setImageBitmap(t.thumb)
        shot.isVisible = t.thumb != null
        // The site's icon replaces the letter badge once it's loaded (normal tabs only).
        favicon.setImageDrawable(null)
        favicon.isVisible = false
        badge.isVisible = true
        if (!private && host.isNotEmpty()) icons.load(t.url) { bmp ->
            if (card.tag !== t) return@load // this card shows another tab by now
            favicon.setImageBitmap(bmp)
            favicon.isVisible = true
            badge.isVisible = false
        }
        card.setOnClickListener { dialog.dismiss(); onSelect(t) }
    }

    private fun host(url: String) = when {
        url.isEmpty() || url == "about:blank" -> ""
        else -> (runCatching { Uri.parse(url).host }.getOrNull() ?: url).removePrefix("www.")
    }

    private fun colorFor(key: String): Int {
        if (key.isEmpty()) return color(R.color.palisade_accent)
        val palette = intArrayOf(
            0xFF3E7BFA.toInt(), 0xFF0E9F8E.toInt(), 0xFFE5484D.toInt(), 0xFF7C3AED.toInt(),
            0xFFF59E0B.toInt(), 0xFF2563EB.toInt(), 0xFFDB2777.toInt(), 0xFF059669.toInt(),
        )
        return palette[(key.hashCode() and 0x7fffffff) % palette.size]
    }
}
