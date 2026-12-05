package com.khumam.gbaduo.cheats

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.khumam.gbaduo.library.ui.Fonts
import com.khumam.gbaduo.library.ui.Pixel
import com.khumam.gbaduo.library.ui.PixelBoxDrawable
import com.khumam.gbaduo.player.PixelMenuDialog

/**
 * The quick menu's Cheats screen, in the same look as [PixelMenuDialog]. Loads RetroArch .cht
 * files into this game's list; each cheat can be turned on or off, starred (favourites stay
 * at the top), moved within its group, or removed from the list.
 *
 * Controller: A on/off, Y favourite, L / R move up / down, X more (also for removing).
 * Touch: tap on/off, hold for more. B or Back closes.
 */
class CheatsDialog(
    context: Context,
    private val store: CheatStore,
    private val session: CheatSession,
    /** Opens the system file picker; calls back on the main thread with the file's text, or null. */
    private val pickFile: ((String?) -> Unit) -> Unit,
    private val onDone: () -> Unit,
) : Dialog(context) {

    private var list = store.load()
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ScrollView

    private fun dp(v: Float) = Pixel.dp(context, v).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.3f)
            setGravity(Gravity.CENTER)
            setWindowAnimations(0)
        }
        setOnDismissListener { session.onApplied = null; onDone() }

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = PixelBoxDrawable(context, Pixel.INK, shadowDp = 5f, borderDp = 3f, border = Pixel.PURPLE_LIGHT, shadowColor = SHADOW)
            val edge = dp(16f)
            setPadding(edge, edge - dp(2f), edge + dp(5f), edge + dp(5f))
        }
        panel.addView(TextView(context).apply {
            text = "CHEATS"
            typeface = Fonts.display(context, bold = true)
            textSize = 15f
            letterSpacing = 0.08f
            setTextColor(Pixel.YELLOW)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4f) })
        panel.addView(TextView(context).apply {
            text = "A on/off · Y favourite · L/R move · X more\nTap on/off · hold for more"
            typeface = Fonts.body(context, 500)
            textSize = 11f
            setTextColor(Pixel.ON_INK_SOFT)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6f) })

        rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(context).apply { isVerticalScrollBarEnabled = true; addView(rows) }
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val screen = context.resources.displayMetrics
        val width = minOf(dp(460f), (screen.widthPixels * 0.92f).toInt())
        setContentView(panel, ViewGroup.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT))
        window?.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        // Taller than ~85% of the screen scrolls.
        val maxHeight = (screen.heightPixels * 0.85f).toInt() - dp(110f)
        scroll.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            if (bottom - top > maxHeight) scroll.layoutParams = scroll.layoutParams.apply { height = maxHeight }
        }

        // The core tells which codes it couldn't read once it has them.
        session.onApplied = { scroll.post { if (isShowing) render(focusedCheatId()) } }
        render(null)
    }

    /** Rebuilds the rows, keeping the cursor on [focusId] (a cheat id), or on the first row. */
    private fun render(focusId: Long?, focusAction: Int = -1) {
        rows.removeAllViews()
        var focus: View? = null
        val actions = buildList<Pair<String, () -> Unit>> {
            add("Load .cht file…" to ::loadFile)
            if (list.cheats.any { it.enabled }) add("Turn all off" to { change(list.allOff(), null) })
            if (!list.isEmpty) add("Remove all…" to ::confirmRemoveAll)
        }
        actions.forEachIndexed { i, (label, action) ->
            val row = row(label, Pixel.PURPLE_DARK).apply { setOnClickListener { action() } }
            if (i == focusAction || (focus == null && i == 0)) focus = row
            rows.addView(row, rowParams())
        }
        if (list.isEmpty) {
            rows.addView(TextView(context).apply {
                text = "No cheats yet. Load a RetroArch .cht file made for this game: its cheats appear here."
                typeface = Fonts.body(context, 500)
                textSize = 13f
                setTextColor(Pixel.ON_INK_SOFT)
                setPadding(dp(4f), dp(10f), dp(4f), dp(4f))
            })
        }
        val rejected = session.rejected
        var dividerAdded = false
        for (cheat in list.cheats) {
            if (!cheat.favorite && !dividerAdded && list.cheats.first().favorite) {
                dividerAdded = true
                rows.addView(View(context).apply { setBackgroundColor(Pixel.PURPLE) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2f)).apply { topMargin = dp(8f) })
            }
            val row = row(label(cheat, cheat.id in rejected), if (cheat.enabled) ON_FILL else Pixel.PURPLE_DARK).apply {
                tag = cheat.id
                setOnClickListener { change(list.toggle(cheat.id), cheat.id) }
                setOnLongClickListener { showActions(cheat.id); true }
            }
            if (cheat.id == focusId) focus = row
            rows.addView(row, rowParams())
        }
        focus?.let { f -> f.post { f.requestFocusFromTouch(); f.requestRectangleOnScreen(android.graphics.Rect(0, 0, f.width, f.height)) } }
    }

    private fun label(cheat: Cheat, rejected: Boolean): String {
        val state = if (cheat.enabled) "ON " else "OFF"
        val star = if (cheat.favorite) "★ " else ""
        val warning = if (rejected && cheat.enabled) "\n⚠ This code wasn't recognised" else ""
        return "$state  $star${cheat.description}$warning"
    }

    private fun rowParams() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6f) }

    private fun row(label: String, fill: Int): TextView {
        val box = PixelBoxDrawable(context, fill, shadowDp = 0f, borderDp = 2f, border = Pixel.PURPLE,
            focusedFill = Pixel.YELLOW, focusedBorder = Pixel.PINK)
        return TextView(context).apply {
            text = label
            typeface = Fonts.body(context, 600)
            textSize = 14f
            setTextColor(Pixel.ON_INK)
            gravity = Gravity.CENTER_VERTICAL
            background = box
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            isClickable = true
            isFocusable = true
            setOnFocusChangeListener { v, focused -> (v as TextView).setTextColor(if (focused) Pixel.INK else Pixel.ON_INK) }
        }
    }

    private fun focusedCheatId(): Long? = currentFocus?.tag as? Long

    /** Saves [next], hands its cheats to the core and redraws with the cursor on [focusId]. */
    private fun change(next: CheatList, focusId: Long?, focusAction: Int = 0) {
        val enabledChanged = next.active() != list.active()
        list = next
        runCatching { store.save(next) }
        if (enabledChanged) session.request(next.active())
        render(focusId, if (focusId == null) focusAction else -1)
    }

    private fun showActions(id: Long) {
        val cheat = list[id] ?: return
        val items = listOf<Pair<String, () -> Unit>>(
            (if (cheat.enabled) "Turn off" else "Turn on") to { change(list.toggle(id), id) },
            (if (cheat.favorite) "Remove from favourites" else "Add to favourites") to { change(list.toggleFavorite(id), id) },
            "Move up" to { change(list.move(id, -1), id) },
            "Move down" to { change(list.move(id, +1), id) },
            "Remove from list" to { remove(id) },
        )
        PixelMenuDialog(context, cheat.description, items).show()
    }

    private fun remove(id: Long) {
        val index = list.cheats.indexOfFirst { it.id == id }
        val next = list.remove(id)
        // The cursor goes to the cheat that took its place, or the one above at the end.
        val neighbour = next.cheats.getOrNull(index)?.id ?: next.cheats.getOrNull(index - 1)?.id
        change(next, neighbour)
    }

    private fun confirmRemoveAll() {
        PixelMenuDialog(context, "Remove all ${list.cheats.size} cheats?", listOf(
            "Keep them" to {},
            "Remove all" to { change(list.clear(), null) },
        )).show()
    }

    private fun loadFile() {
        pickFile load@{ text ->
            if (text == null) return@load
            val parsed = ChtFile.parse(text)
            if (parsed.isEmpty) {
                toast("That file has no cheats in RetroArch's .cht format.")
                return@load
            }
            val (next, added) = list.addAll(parsed.entries)
            val focusId = next.cheats.firstOrNull { it.id !in list.cheats.map(Cheat::id) }?.id
            change(next, focusId)
            val parts = buildList {
                add(if (added == 1) "Added 1 cheat" else "Added $added cheats")
                val duplicates = parsed.entries.size - added
                if (duplicates > 0) add("$duplicates already in the list")
                if (parsed.skipped > 0) add("${parsed.skipped} skipped: RetroArch memory-search cheats aren't supported")
            }
            toast(parts.joinToString(". ") + ".")
        }
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val id = focusedCheatId()
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> { if (event.repeatCount == 0) currentFocus?.performClick(); return true }
                KeyEvent.KEYCODE_BUTTON_B -> { if (event.repeatCount == 0) cancel(); return true }
                KeyEvent.KEYCODE_BUTTON_Y -> { if (id != null && event.repeatCount == 0) change(list.toggleFavorite(id), id); return true }
                KeyEvent.KEYCODE_BUTTON_X -> { if (id != null && event.repeatCount == 0) showActions(id); return true }
                KeyEvent.KEYCODE_BUTTON_L1 -> { if (id != null) change(list.move(id, -1), id); return true }
                KeyEvent.KEYCODE_BUTTON_R1 -> { if (id != null) change(list.move(id, +1), id); return true }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        const val SHADOW = 0x99000000.toInt()
        /** A cheat that is on: a greener face than the off rows. */
        const val ON_FILL = 0xFF2E5A4C.toInt()
    }
}
