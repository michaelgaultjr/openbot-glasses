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
    private lateinit var bridgeBox: LinearLayout
    private lateinit var bridgeUrl: EditText
    private lateinit var bridgeKey: EditText
    private lateinit var quickBox: LinearLayout
    private lateinit var api: EditText
    private lateinit var apiKey: EditText
    private lateinit var model: EditText
    private lateinit var vision: EditText
    private lateinit var backups: BackupActions
    private lateinit var exportButton: Button
    private lateinit var importButton: Button
    private lateinit var backupHint: TextView
    private var backupProgress: String? = null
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
        root.addView(label("OPENBOT   /   LINK     0.8.2", 12, mint, true))
        root.addView(label("Agent servers", 28, Color.WHITE, true))
        status = label(Live.state.value, 15, mint)
        root.addView(status)
        start = button("Start servers", true) { toggle() }
        root.addView(start)
        backups = BackupActions(this, { backupProgress = it; controls() }, ::notice, ::restore)
        val transfer = LinearLayout(this)
        exportButton = button("Export settings") { exportSettings() }
        importButton = button("Import settings") { backups.importSettings() }
        transfer.addView(exportButton, LinearLayout.LayoutParams(0, -2, 1f))
        transfer.addView(importButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        root.addView(transfer)
        backupHint = label("", 13)
        root.addView(backupHint)
        connection = card(root)
        connection.addView(label("OpenBot connection", 18, Color.WHITE, true))
        connection.addView(label("Use an MCP grant with Tasks and Chats for the agents you want to connect.", 14))
        endpoint = field(connection, "OpenBot MCP URL", config.url)
        token = field(connection, "OpenBot MCP key", config.key, secret = true)
        find = button("Find agents") { discover() }
        connection.addView(find)
        list = column()
        root.addView(list)
        bridgeBox = card(root)
        bridgeBox.addView(label("Reply bridge", 18, Color.WHITE, true))
        bridgeBox.addView(label("Use your existing Linux OpenBot Glasses bridge with Local scripts enabled. Link reads delivery results only. Independent WCS announcements can still play.", 14))
        bridgeUrl = field(bridgeBox, "Bridge base URL including port, without /v1", config.bridgeUrl)
        bridgeKey = field(bridgeBox, "Bridge token · separate from MCP", config.bridgeKey, secret = true)
        quickBox = card(root)
        quickBox.addView(label("Quick response model", 18, Color.WHITE, true))
        quickBox.addView(label("Only checked agents use this server. It receives requests, tool results and photos. Use a trusted endpoint such as your own oMLX server.", 14))
        val settings = config.assistant
        api = field(quickBox, "OpenAI-compatible base URL ending in /v1", settings.url)
        model = field(quickBox, "Model ID", settings.model)
        apiKey = field(quickBox, "Model server key · optional", settings.key, secret = true)
        vision = field(quickBox, "Vision model ID · defaults to the same model", settings.vision)
        quickBox.addView(label("Thinking is disabled. Visor handles simple phone and glasses actions. The model can see the results of those tools. OpenBot handles longer requests.", 13))
        render()
        lifecycleScope.launch {
            Live.state.collect { status.text = it; controls() }
        }
        lifecycleScope.launch {
            Live.receipts.collect { receipts -> cards.forEach { it.receipt.text = receipts[it.agent.id].orEmpty() } }
        }
        lifecycleScope.launch {
            Live.photos.collect { photos -> cards.forEach { it.showPhoto(photos[it.agent.id].orEmpty()) } }
        }
        if (store.enabled) startForegroundService(Intent(this, LinkService::class.java))
    }

    override fun onDestroy() {
        if (::backups.isInitialized) backups.dismiss()
        super.onDestroy()
    }

    private fun notice(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun exportSettings() {
        val url = endpoint.text.toString().trim()
        val key = token.text.toString().trim()
        if (config.agents.isNotEmpty() && (url != config.url || key != config.key))
            return notice("Refresh agents after changing the OpenBot connection.")
        val settings = if (store.enabled) config else snapshot().copy(url = url, key = key)
        backups.exportSettings(settings)
    }

    private fun restore(settings: LinkSettings) {
        if (store.enabled || busy || backupProgress != null) return notice("Stop and edit before importing.")
        try {
            store.save(settings)
        } catch (_: Exception) {
            return notice("Could not save settings on this phone.")
        }
        config = settings
        endpoint.setText(settings.url)
        token.setText(settings.key)
        bridgeUrl.setText(settings.bridgeUrl)
        bridgeKey.setText(settings.bridgeKey)
        api.setText(settings.assistant.url)
        apiKey.setText(settings.assistant.key)
        model.setText(settings.assistant.model)
        vision.setText(settings.assistant.vision)
        Live.receipts.value = emptyMap()
        Live.photos.value = emptyMap()
        render()
        Live.state.value = if (cards.isEmpty()) "Settings imported. Find agents to continue."
            else "Settings imported. Review and start your servers."
    }

    private fun showError(message: String) {
        Live.state.value = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun snapshot() = config.copy(agents = cards.map { it.settings() },
        bridgeUrl = bridgeUrl.text.toString().trim().trimEnd('/'), bridgeKey = bridgeKey.text.toString().trim(),
        assistant = QuickSettings(api.text.toString().trim().trimEnd('/'), model.text.toString().trim(),
            apiKey.text.toString().trim(), vision.text.toString().trim()))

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
        } catch (e: SetupError) {
            showError(e.message.orEmpty())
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
        val available = !busy && backupProgress == null
        val edit = available && !running
        exportButton.isEnabled = available
        importButton.isEnabled = edit
        backupHint.text = backupProgress ?: if (running) "Tap Stop and edit to import a backup." else ""
        backupHint.visibility = if (backupHint.text.isEmpty()) View.GONE else View.VISIBLE
        connection.visibility = if (running) View.GONE else View.VISIBLE
        endpoint.isEnabled = edit
        token.isEnabled = edit
        find.isEnabled = edit
        find.text = if (busy) "Finding agents…" else if (cards.isEmpty()) "Find agents" else "Refresh agents"
        start.visibility = if (cards.isEmpty()) View.GONE else View.VISIBLE
        start.isEnabled = available
        start.text = if (running) "Stop and edit" else "Save and start servers"
        cards.forEach { it.refresh(edit, running) }
        bridgeBox.visibility = if (!running && cards.any { it.waits() }) View.VISIBLE else View.GONE
        bridgeUrl.isEnabled = edit
        bridgeKey.isEnabled = edit
        quickBox.visibility = if (!running && cards.any { it.usesQuick() }) View.VISIBLE else View.GONE
        listOf(api, apiKey, model, vision).forEach { it.isEnabled = edit }
    }

    private inner class AgentCard(val agent: AgentSettings) {
        private val panel = card(list)
        private val on = CheckBox(this@LinkActivity)
        private val details = column()
        private val quick = CheckBox(this@LinkActivity)
        private val lead = SeekBar(this@LinkActivity)
        private val leadLabel = label("", 14)
        private val waitLabel = label("", 15, mint)
        private val slider = SeekBar(this@LinkActivity)
        private val quickHint = label("", 13)
        private val replace = CheckBox(this@LinkActivity)
        private val editor = column()
        private val prompt: EditText
        private val summary = label("", 14)
        private val photoLine = label("", 13, muted)
        private val probeResult = label("", 13, mint)
        private val probe = button("Test vision") { testVision() }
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
            quick.text = "Quick response"
            quick.setTextColor(Color.WHITE)
            quick.isChecked = agent.quick
            quick.isSaveEnabled = false
            details.addView(quick)
            details.addView(quickHint)
            details.addView(waitLabel)
            slider.max = 40
            slider.progress = agent.windowMs / 250
            slider.isSaveEnabled = false
            slider.contentDescription = "Response window in quarter seconds"
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) { if (fromUser) controls() }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
            details.addView(slider)
            details.addView(leadLabel)
            lead.max = 20
            lead.progress = agent.leadMs / 50
            lead.isSaveEnabled = false
            lead.contentDescription = "Echo head start in 50 millisecond steps"
            lead.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) { if (fromUser) controls() }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
            details.addView(lead)
            quick.setOnCheckedChangeListener { _, _ -> controls() }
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
            details.addView(photoLine)
            details.addView(probe)
            details.addView(probeResult)
            showPhoto(Live.photos.value[agent.id].orEmpty())
            on.setOnCheckedChangeListener { _, _ -> controls() }
            replace.setOnCheckedChangeListener { _, _ -> controls() }
            prompt.doAfterTextChanged { preview() }
        }
        fun showPhoto(line: String) {
            photoLine.text = if (line.isBlank()) "" else "Last camera request\n$line"
            photoLine.visibility = if (line.isBlank()) View.GONE else View.VISIBLE
        }

        private fun testVision() {
            if (!store.enabled || !quick.isChecked) return
            val target = config.assistant
            probe.isEnabled = false
            probeResult.text = "Sending a generated number image to " + target.visionId + "…"
            lifecycleScope.launch {
                try {
                    val ok = VisionProbe.test(target)
                    probeResult.text = if (ok) "Passed · " + target.visionId + " read the image."
                        else "Could not verify the number. Check the vision model and image support."
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { probeResult.text = VisionInput.failure(e) }
                finally { probe.isEnabled = true }
            }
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
            val race = slider.progress > 0 && quick.isChecked
            lead.isEnabled = edit
            lead.visibility = if (race && !running) View.VISIBLE else View.GONE
            leadLabel.visibility = if (race) View.VISIBLE else View.GONE
            leadLabel.text = "Echo head start · " + minOf(lead.progress * 50, slider.progress * 250) + " ms"
            slider.isEnabled = edit
            slider.visibility = if (running) View.GONE else View.VISIBLE
            waitLabel.text = if (slider.progress == 0) "Response window · Off" else "Response window · " + (slider.progress / 4.0) + " s"
            probe.visibility = if (running && quick.isChecked) View.VISIBLE else View.GONE
            probeResult.visibility = probe.visibility
            if (!running) probeResult.text = ""
            quick.isEnabled = edit
            quick.visibility = if (running) View.GONE else View.VISIBLE
            quickHint.text = when {
                !quick.isChecked -> "Direct to OpenBot"
                running -> "Quick response · " + config.assistant.model
                else -> "Configure the model below. Use this URL as a voice provider for Visor tools."
            }
            replace.isEnabled = edit
            replace.visibility = if (running) View.GONE else View.VISIBLE
            editor.visibility = if (!running && replace.isChecked) View.VISIBLE else View.GONE
            prompt.isEnabled = edit
            preview()
        }
        fun waits() = on.isChecked && slider.progress > 0
        fun usesQuick() = on.isChecked && quick.isChecked
        fun settings() = agent.copy(enabled = on.isChecked, quick = quick.isChecked, windowMs = slider.progress * 250, leadMs = lead.progress * 50, replace = replace.isChecked, instructions = prompt.text.toString())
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
