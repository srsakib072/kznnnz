package com.tapdeck.remote

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.min

private val BG = Color.parseColor("#0E1A20")
private val CARD = Color.parseColor("#15252C")
private val LINE = Color.parseColor("#233740")
private val INK = Color.parseColor("#E5EEF1")
private val MUTE = Color.parseColor("#7B909A")
private val ACC = Color.parseColor("#4CC7BD")
private val ON = Color.parseColor("#06201E")
private val OK = Color.parseColor("#4CC98A")
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private val SHIFTED = mapOf(
    '1' to '!', '2' to '@', '3' to '#', '4' to '$', '5' to '%', '6' to '^', '7' to '&', '8' to '*',
    '9' to '(', '0' to ')', '`' to '~', '-' to '_', '=' to '+', '[' to '{', ']' to '}', '\\' to '|',
    ';' to ':', '\'' to '"', ',' to '<', '.' to '>', '/' to '?'
)

private val KEY_LAYOUT: List<List<String>> = listOf(
    listOf("fn:Fn", "esc:Esc", "tab:Tab", "caps:Caps", "delete:Del", "left:←", "up:↑", "down:↓", "right:→"),
    "1234567890".map { it.toString() },
    "qwertyuiop".map { it.toString() },
    "asdfghjkl".map { it.toString() } + "enter:Enter:1.8",
    listOf("shift:Shift:1.5") + "zxcvbnm".map { it.toString() } + "backspace:⌫:1.5",
    "`-=[]\\;',./".map { it.toString() },
    listOf("win:Win:1.3", "ctrl:Ctrl:1.3", "alt:Alt:1.3", "shift:Shift:1.3", "space:Space:3")
)

class MainActivity : Activity() {

    private class KeyInfo(val view: TextView, val name: String?, val ch: Char?, val row: Int)

    private lateinit var hidc: HidController
    private lateinit var statusView: TextView
    private lateinit var hintView: TextView
    private lateinit var padPanel: View
    private lateinit var keyPanel: View
    private lateinit var tabPad: TextView
    private lateinit var tabKey: TextView
    private lateinit var numRow: LinearLayout
    private lateinit var holdView: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val keyInfos = mutableListOf<KeyInfo>()

    private val mods = mapOf("win" to Keys.WIN, "ctrl" to Keys.CTRL, "alt" to Keys.ALT, "shift" to Keys.SHIFT)
    private val held = mutableMapOf("win" to 0, "ctrl" to 0, "alt" to 0, "shift" to 0) // 0 off, 1 next key, 2 locked
    private var fnOn = false
    private var speed = 2f
    private var mouseBits = 0
    private var holdOn = false
    private var accX = 0f
    private var accY = 0f
    private var accWheel = 0f
    private var started = false
    private var tab = "pad"
    private var lpRun: Runnable? = null
    private var lpDone = true
    private var repRun: Runnable? = null

    private val dens: Float get() = resources.displayMetrics.density

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hidc = HidController(this) { s -> runOnUiThread { setStatus(s) } }
        setContentView(buildUi())
        paintKeys()
        if (permsOk()) tryStart() else requestPermissions(needed(), 1)
    }

    override fun onResume() {
        super.onResume()
        if (!started && permsOk()) tryStart()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        hidc.keyboard(0, 0)
        hidc.stop()
    }

    private fun needed(): Array<String> =
        if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        else emptyArray()

    private fun permsOk() = needed().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (permsOk()) tryStart() else setStatus("Bluetooth permission is needed")
    }

    private fun adapter(): BluetoothAdapter? =
        (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    private fun tryStart() {
        if (started) return
        val a = adapter()
        if (a == null) { setStatus("This device has no Bluetooth"); return }
        if (!a.isEnabled) { setStatus("Turn Bluetooth on, then come back to this app"); return }
        started = true
        hidc.start(a)
    }

    private fun setStatus(s: String) {
        statusView.text = s
        statusView.setTextColor(if (s.startsWith("Connected")) OK else MUTE)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- actions

    private fun pickPc() {
        val a = adapter()
        if (a == null || !started) { toast("Bluetooth is not ready yet"); return }
        val list = try { a.bondedDevices.toList() } catch (e: Exception) { emptyList() }
        if (list.isEmpty()) { toast("No paired devices. Tap Pair first."); return }
        val names = list.map { it.name ?: it.address }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Connect to").setItems(names) { _, i -> hidc.connect(list[i]) }.show()
    }

    private fun makeVisible() {
        try {
            startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
            )
        } catch (e: Exception) {
            toast("Could not open the Bluetooth visibility dialog")
        }
    }

    // ---------------------------------------------------------------- modifiers and keys

    private fun modBits(): Int {
        var m = 0
        for ((k, v) in held) if (v > 0) m = m or mods.getValue(k)
        return m
    }

    private fun setMod(name: String, s: Int) {
        held[name] = s
        hidc.keyboard(modBits(), 0)
        paintKeys()
    }

    private fun consumeOnce() {
        var changed = false
        for (k in held.keys.toList()) if (held[k] == 1) { held[k] = 0; changed = true }
        if (changed) { hidc.keyboard(modBits(), 0); paintKeys() }
    }

    private fun tap(code: Int) {
        if (code == 0) return
        val m = modBits()
        hidc.keyboard(m, code)
        hidc.keyboard(m, 0)
        consumeOnce()
    }

    private fun stopRep() {
        repRun?.let { handler.removeCallbacks(it) }
        repRun = null
    }

    // ---------------------------------------------------------------- mouse

    private fun padMove(dx: Float, dy: Float) {
        val ddx = dx / dens
        val ddy = dy / dens
        val g = speed * (1f + min(hypot(ddx, ddy) / 20f, 1.5f))
        accX += ddx * g
        accY += ddy * g
        val ix = accX.toInt()
        val iy = accY.toInt()
        if (ix != 0 || iy != 0) { hidc.mouse(mouseBits, ix, iy, 0); accX -= ix; accY -= iy }
    }

    private fun flushWheel() {
        val w = (accWheel / 12f).toInt()
        if (w != 0) { hidc.mouse(mouseBits, 0, 0, w); accWheel -= w * 12f }
    }

    private fun click(right: Boolean) {
        val b = if (right) 2 else 1
        hidc.mouse(mouseBits or b, 0, 0, 0)
        hidc.mouse(mouseBits, 0, 0, 0)
        consumeOnce()
    }

    // ---------------------------------------------------------------- UI helpers

    private fun dp(v: Int) = (v * dens).toInt()

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    private fun bg(fill: Int, stroke: Int, radius: Int = 10, strokeDp: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(strokeDp), stroke)
    }

    private fun label(t: String, size: Float = 14f, color: Int = INK, grav: Int = Gravity.CENTER): TextView =
        TextView(this).apply { text = t; textSize = size; setTextColor(color); gravity = grav }

    /** A button that reacts the moment the finger touches it. */
    private fun key(t: String, onDown: () -> Unit, onUp: () -> Unit = {}, onCancel: () -> Unit = onUp): TextView =
        label(t).apply {
            background = bg(CARD, LINE)
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { v.alpha = 0.55f; onDown() }
                    MotionEvent.ACTION_UP -> { v.alpha = 1f; onUp() }
                    MotionEvent.ACTION_CANCEL -> { v.alpha = 1f; onCancel() }
                }
                true
            }
        }

    private fun smallButton(t: String, onTap: () -> Unit): TextView =
        label(t).apply { background = bg(CARD, LINE); setOnClickListener { onTap() } }

    // ---------------------------------------------------------------- keyboard

    private fun modKey(t: String, name: String): TextView = key(
        t,
        onDown = {
            lpDone = false
            if (name != "shift") {
                val r = Runnable {
                    lpDone = true
                    if ((held[name] ?: 0) > 0) setMod(name, 0)
                    else {
                        hidc.keyboard(modBits() or mods.getValue(name), 0)
                        hidc.keyboard(modBits(), 0)
                    }
                }
                lpRun = r
                handler.postDelayed(r, 450)
            }
        },
        onUp = {
            lpRun?.let { handler.removeCallbacks(it) }
            if (!lpDone) setMod(name, ((held[name] ?: 0) + 1) % 3)
            lpDone = true
        },
        onCancel = {
            lpRun?.let { handler.removeCallbacks(it) }
            lpDone = true
        }
    )

    private fun actionKey(t: String, name: String): TextView {
        val code = Keys.named[name] ?: 0
        val repeat = name in setOf("backspace", "delete", "left", "right", "up", "down")
        return key(t, {
            tap(code)
            if (repeat) {
                val r = object : Runnable {
                    override fun run() { tap(code); handler.postDelayed(this, 55) }
                }
                repRun = r
                handler.postDelayed(r, 400)
            }
        }, { stopRep() }, { stopRep() })
    }

    private fun mkKey(spec: String, row: Int): TextView {
        val parts = if (spec.length > 1) spec.split(":") else listOf(spec)
        val name: String? = if (spec.length > 1) parts[0] else null
        val ch: Char? = if (spec.length == 1) spec[0] else null
        val text = if (name != null) parts[1] else spec
        val w = parts.getOrNull(2)?.toFloat() ?: 1f
        val v: TextView = when {
            name != null && name in mods -> modKey(text, name)
            name == "fn" -> key(text, { fnOn = !fnOn; buildNumRow(); paintKeys() })
            name != null -> actionKey(text, name)
            else -> key(text, { tap(Keys.forChar(ch!!)) })
        }
        v.layoutParams = lp(0, MATCH, w).apply { setMargins(dp(2), 0, dp(2), 0) }
        keyInfos.add(KeyInfo(v, name, ch, row))
        return v
    }

    private fun buildNumRow() {
        numRow.removeAllViews()
        keyInfos.removeAll { it.row == 1 }
        val specs = if (fnOn) (1..12).map { "f$it:F$it" } else "1234567890".map { it.toString() }
        specs.forEach { numRow.addView(mkKey(it, 1)) }
    }

    private fun paintKeys() {
        val shiftOn = (held["shift"] ?: 0) > 0
        for (k in keyInfos) {
            val c = k.ch
            if (c != null) {
                k.view.text = when {
                    c in 'a'..'z' -> if (shiftOn) c.uppercase() else c.toString()
                    shiftOn -> (SHIFTED[c] ?: c).toString()
                    else -> c.toString()
                }
            }
            val st = k.name?.let { held[it] } ?: 0
            val locked = st == 2 || (k.name == "fn" && fnOn)
            when {
                locked -> { k.view.background = bg(ACC, ACC); k.view.setTextColor(ON) }
                st == 1 -> { k.view.background = bg(Color.TRANSPARENT, ACC, 10, 2); k.view.setTextColor(ACC) }
                else -> { k.view.background = bg(CARD, LINE); k.view.setTextColor(INK) }
            }
        }
        val h = held.filter { it.value > 0 }.keys.map { n -> n.replaceFirstChar { it.uppercase() } }
        hintView.text = when {
            h.isNotEmpty() -> "Holding ${h.joinToString(" + ")}. Now press a key."
            tab == "kb" -> "Win, Ctrl, Alt, Shift: tap once for the next key, twice to lock, press and hold to tap alone."
            else -> ""
        }
    }

    // ---------------------------------------------------------------- layout

    private fun setTab(t: String) {
        tab = t
        padPanel.visibility = if (t == "pad") View.VISIBLE else View.GONE
        keyPanel.visibility = if (t == "kb") View.VISIBLE else View.GONE
        tabPad.background = if (t == "pad") bg(CARD, ACC) else bg(BG, LINE)
        tabKey.background = if (t == "kb") bg(CARD, ACC) else bg(BG, LINE)
        paintKeys()
    }

    private fun styleHold() {
        holdView.background = if (holdOn) bg(ACC, ACC) else bg(CARD, LINE)
        holdView.setTextColor(if (holdOn) ON else INK)
    }

    private fun mouseBtn(t: String, bit: Int): TextView {
        val release = {
            mouseBits = if (bit == 1 && holdOn) mouseBits else mouseBits and bit.inv()
            hidc.mouse(mouseBits, 0, 0, 0)
            consumeOnce()
        }
        return key(t, { mouseBits = mouseBits or bit; hidc.mouse(mouseBits, 0, 0, 0) }, release, release)
    }

    private fun buildPad(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val pad = PadView(
            this,
            { dx, dy -> padMove(dx, dy) },
            { dy -> accWheel += dy / dens; flushWheel() },
            { two -> click(two) }
        )
        pad.background = bg(CARD, LINE, 20)
        col.addView(pad, lp(MATCH, 0, 1f))

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(mouseBtn("Left click", 1), lp(0, MATCH, 2f).apply { rightMargin = dp(4) })
        holdView = key("Hold", {
            holdOn = !holdOn
            mouseBits = if (holdOn) mouseBits or 1 else mouseBits and 1.inv()
            hidc.mouse(mouseBits, 0, 0, 0)
            styleHold()
        })
        btns.addView(holdView, lp(0, MATCH, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        btns.addView(mouseBtn("Right click", 2), lp(0, MATCH, 2f).apply { leftMargin = dp(4) })
        col.addView(btns, lp(MATCH, dp(46)).apply { topMargin = dp(10) })

        val media = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Vol−" to 2, "Vol+" to 1, "Mute" to 4, "Play" to 8).forEach { (t, bit) ->
            media.addView(
                key(t, { hidc.consumer(bit) }, { hidc.consumer(0) }),
                lp(0, MATCH, 1f).apply { setMargins(dp(2), 0, dp(2), 0) }
            )
        }
        col.addView(media, lp(MATCH, dp(40)).apply { topMargin = dp(8) })

        val speedRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        speedRow.addView(label("Speed", 13f, MUTE), lp(WRAP, WRAP))
        val seek = SeekBar(this).apply {
            max = 6
            progress = 2
            progressTintList = ColorStateList.valueOf(ACC)
            thumbTintList = ColorStateList.valueOf(ACC)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { speed = 1f + p * 0.5f }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        speedRow.addView(seek, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        col.addView(speedRow, lp(MATCH, WRAP).apply { topMargin = dp(6) })
        return col
    }

    private fun buildKeyboard(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        KEY_LAYOUT.forEachIndexed { i, specs ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (i == 1) numRow = row else specs.forEach { row.addView(mkKey(it, i)) }
            col.addView(row, lp(MATCH, 0, 1f).apply { setMargins(0, dp(2), 0, dp(2)) })
        }
        buildNumRow()
        wrap.addView(col, lp(0, MATCH, 1f))

        val strip = StripView(this) { dy -> accWheel -= dy / dens * 1.5f; flushWheel() }
        strip.background = bg(CARD, LINE, 14)
        wrap.addView(strip, lp(dp(42), MATCH).apply { leftMargin = dp(8) })
        return wrap
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(12), dp(16), dp(12), dp(12))
        }
        root.addView(label("TapDeck", 18f, INK, Gravity.START).apply { typeface = Typeface.DEFAULT_BOLD }, lp(MATCH, WRAP))
        statusView = label("Starting…", 13f, MUTE, Gravity.START)
        root.addView(statusView, lp(MATCH, WRAP).apply { topMargin = dp(2) })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(smallButton("Connect PC") { pickPc() }, lp(0, MATCH, 1f).apply { rightMargin = dp(6) })
        actions.addView(smallButton("Pair (make visible)") { makeVisible() }, lp(0, MATCH, 1f))
        root.addView(actions, lp(MATCH, dp(40)).apply { topMargin = dp(10) })

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabPad = smallButton("Touchpad") { setTab("pad") }
        tabKey = smallButton("Keyboard") { setTab("kb") }
        tabs.addView(tabPad, lp(0, MATCH, 1f).apply { rightMargin = dp(6) })
        tabs.addView(tabKey, lp(0, MATCH, 1f))
        root.addView(tabs, lp(MATCH, dp(38)).apply { topMargin = dp(10) })

        hintView = label("", 12f, MUTE)
        root.addView(hintView, lp(MATCH, WRAP).apply { topMargin = dp(6); bottomMargin = dp(6) })

        padPanel = buildPad()
        keyPanel = buildKeyboard()
        root.addView(padPanel, lp(MATCH, 0, 1f))
        root.addView(keyPanel, lp(MATCH, 0, 1f))
        setTab("pad")
        return root
    }
}
