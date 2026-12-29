package com.thegaultfamily.openbotglasses

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

class LinkActivity : ComponentActivity() {
    private val ink = Color.rgb(16, 24, 32)
    private val mint = Color.rgb(125, 226, 195)
    private val muted = Color.rgb(180, 196, 211)
    private lateinit var store: Store
    private lateinit var config: LinkSettings
    private lateinit var endpoint: EditText
    private lateinit var token: EditText
    private lateinit var list: LinearLayout
    private lateinit var start: Button
    private lateinit var find: Button
    private lateinit var status: TextView
    private lateinit var connection: LinearLayout
    private var busy = false
    private val cards = mutableListOf<AgentCard>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        config = store.load()
        val scroll = ScrollView(this).apply { setBackgroundColor(ink); isFillViewport = true }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val edge = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(edge.left, edge.top, edge.right, edge.bottom)
            insets
        }
        val root = column().apply {
            setPadding(dp(20), dp(20), dp(20), dp(32))
            isFocusableInTouchMode = true
        }
        scroll.addView(root)
        setContentView(scroll)
        root.addView(label("OPENBOT   /   LINK     0.6", 12, mint, true))
        root.addView(label("Agent servers", 28, Color.WHITE, true))
        status = label(Live.state.value, 15, mint)
        root.addView(status)
        start = button("Start servers", true) { toggle() }
        root.addView(start)
        connection = card(root)
        connection.addView(label("OpenBot connection", 18, Color.WHITE, true))
        connection.addView(label("Use an MCP grant with Tasks and Chats for the agents you want to connect.", 14))
        endpoint = field(connection, "OpenBot MCP URL", config.url)
        token = field(connection, "OpenBot MCP key", config.key, secret = true)
        find = button("Find agents") { discover() }
        connection.addView(find)
        list = column()
        root.addView(list)
        render()
        lifecycleScope.launch {
            Live.state.collect { status.text = it; controls() }
        }
        lifecycleScope.launch {
            Live.receipts.collect { receipts -> cards.forEach { it.receipt.text = receipts[it.agent.id].orEmpty() } }
        }
        if (store.enabled) startForegroundService(Intent(this, LinkService::class.java))
    }

    private fun showError(message: String) {
        Live.state.value = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun snapshot() = config.copy(agents = cards.map { it.settings() })

    private fun discover() {
        val url = endpoint.text.toString().trim()
        val key = token.text.toString().trim()
        busy = true
        controls()
        Live.state.value = "Finding agents…"
        lifecycleScope.launch {
            try {
                val rows = OpenBotClient(url, key).connect()
                val fresh = snapshot().discovered(url, key, rows)
                store.save(fresh)
                config = fresh
                render()
                Live.state.value = if (cards.isEmpty()) "No shared agents. Check the MCP grant." else "Choose which servers to start."
            } catch (e: CancellationException) { throw e }
            catch (e: SetupError) { showError(e.message.orEmpty()) }
            catch (_: Exception) { showError("Cannot reach OpenBot. Check the MCP address and network.") }
            finally { busy = false; controls() }
        }
    }

    private fun toggle() {
        val intent = Intent(this, LinkService::class.java)
        if (store.enabled) {
            store.enabled = false
            stopService(intent)
            Live.state.value = "Stopped"
            Live.receipts.value = emptyMap()
            controls()
            return
        }
        if (endpoint.text.toString().trim() != config.url || token.text.toString().trim() != config.key)
            return showError("Find agents again after changing the connection.")
        val draft = snapshot()
        if (draft.agents.none { it.enabled }) return showError("Enable at least one agent.")
        val missing = draft.agents.firstOrNull { it.enabled && it.replace && it.instructions.isBlank() }
        if (missing != null) return showError("Enter custom instructions for " + missing.name + " or switch them off.")
        try {
            draft.active()
            store.save(draft)
            config = draft
            store.enabled = true
            Live.state.value = "Starting…"
            startForegroundService(intent)
        } catch (_: Exception) {
            store.enabled = false
            showError("Could not start servers. Check settings.")
        }
        controls()
    }

    private fun render() {
        list.removeAllViews()
        cards.clear()
        config.agents.forEach { cards.add(AgentCard(it)) }
        controls()
    }

    private fun controls() {
        val running = store.enabled
        val edit = !busy && !running
        connection.visibility = if (running) View.GONE else View.VISIBLE
        endpoint.isEnabled = edit
        token.isEnabled = edit
        find.isEnabled = edit
        find.text = if (busy) "Finding agents…" else if (cards.isEmpty()) "Find agents" else "Refresh agents"
        start.visibility = if (cards.isEmpty()) View.GONE else View.VISIBLE
        start.isEnabled = !busy
        start.text = if (running) "Stop and edit" else "Save and start servers"
        cards.forEach { it.refresh(edit, running) }
    }

    private inner class AgentCard(val agent: AgentSettings) {
        private val panel = card(list)
        private val on = CheckBox(this@LinkActivity)
        private val details = column()
        private val replace = CheckBox(this@LinkActivity)
        private val editor = column()
        private val prompt: EditText
        private val summary = label("", 14)
        val receipt = label(Live.receipts.value[agent.id].orEmpty(), 13, mint)
        init {
            on.text = agent.name
            on.textSize = 19f
            on.setTextColor(Color.WHITE)
            on.isChecked = agent.enabled
            on.isSaveEnabled = false
            panel.addView(on)
            panel.addView(details)
            details.addView(label(agent.url, 15, mint).apply { typeface = Typeface.MONOSPACE })
            val row = LinearLayout(this@LinkActivity)
            details.addView(row)
            row.addView(button("Copy URL") { copy("Server URL", agent.url) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("Copy API key") { copy("Agent API key", agent.key) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
            replace.text = "Custom instructions"
            replace.setTextColor(Color.WHITE)
            replace.isChecked = agent.replace
            replace.isSaveEnabled = false
            details.addView(replace)
            details.addView(editor)
            prompt = field(editor, "Replace incoming instructions with", agent.instructions, multiline = true)
            prompt.hint = "Paste a skill reference or write instructions"
            details.addView(summary)
            details.addView(receipt)
            on.setOnCheckedChangeListener { _, _ -> controls() }
            replace.setOnCheckedChangeListener { _, _ -> controls() }
            prompt.doAfterTextChanged { preview() }
        }
        private fun preview() {
            val prefix = prompt.text.toString().trim()
            summary.text = when {
                !replace.isChecked -> "Keeps incoming instructions and the latest request."
                store.enabled -> "Custom instructions · latest request only"
                prefix.isEmpty() -> "Your text will replace the original instructions. Link adds a space and the request."
                else -> "Example sent to OpenBot\n" + prefix + " Check my calendar."
            }
        }
        fun refresh(edit: Boolean, running: Boolean) {
            panel.visibility = if (running && !on.isChecked) View.GONE else View.VISIBLE
            details.visibility = if (on.isChecked) View.VISIBLE else View.GONE
            on.isEnabled = edit
            replace.isEnabled = edit
            replace.visibility = if (running) View.GONE else View.VISIBLE
            editor.visibility = if (!running && replace.isChecked) View.VISIBLE else View.GONE
            prompt.isEnabled = edit
            preview()
        }
        fun settings() = agent.copy(enabled = on.isChecked, replace = replace.isChecked, instructions = prompt.text.toString())
    }

    private fun copy(title: String, value: String) {
        val clip = ClipData.newPlainText(title, value)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        Toast.makeText(this, "$title copied", Toast.LENGTH_SHORT).show()
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun card(parent: LinearLayout): LinearLayout {
        val c = column().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { setColor(Color.rgb(26, 37, 48)); cornerRadius = dp(16).toFloat() }
        }
        parent.addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        return c
    }
    private fun label(value: String, size: Int, color: Int = muted, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        setPadding(0, dp(6), 0, dp(8))
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun field(parent: LinearLayout, title: String, value: String, secret: Boolean = false, multiline: Boolean = false): EditText {
        parent.addView(label(title, 13))
        return EditText(this).apply {
            setText(value)
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
            setSingleLine(!multiline)
            if (multiline) { minLines = 2; maxLines = 6 }
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            parent.addView(this)
        }
    }
    private fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setTextColor(if (primary) ink else mint)
        backgroundTintList = android.content.res.ColorStateList.valueOf(if (primary) mint else Color.rgb(37, 57, 70))
        setOnClickListener { action() }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
