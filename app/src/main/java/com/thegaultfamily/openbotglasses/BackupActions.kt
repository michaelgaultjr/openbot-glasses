package com.thegaultfamily.openbotglasses

import android.app.AlertDialog
import android.content.ContentResolver
import android.net.Uri
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import java.net.URI
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.*

// Keep only sealed bytes while the document picker is open, including across rotation.
internal class PendingExport : ViewModel() {
    var encrypted: ByteArray? = null
}

internal class BackupActions(
    private val activity: ComponentActivity,
    private val status: (String?) -> Unit,
    private val notice: (String) -> Unit,
    private val restore: (LinkSettings) -> Unit
) {
    private val pending by activity.viewModels<PendingExport>()
    private val files get() = activity.contentResolver
    private var dialog: AlertDialog? = null

    private val saveFile = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val data = pending.encrypted
        pending.encrypted = null
        if (uri != null) {
            if (data == null) notice("Export interrupted. Please export again.")
            else work("Saving backup…", "Could not save the backup. Try a different folder.", {
                document(uri)
                checkNotNull(files.openOutputStream(uri, "wt")).use { it.write(data) }
            }) { notice("Encrypted settings exported.") }
        }
    }

    private val chooseFile = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work("Reading backup…", "Choose a supported OpenBot Link backup up to 1 MiB.", {
            document(uri)
            checkNotNull(files.openInputStream(uri)).use { SettingsBackup.read(it) }
        }) { unlock(it) }
    }

    private fun document(uri: Uri) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    }

    fun importSettings() {
        try { chooseFile.launch(arrayOf("*/*")) }
        catch (_: Exception) { notice("Could not open the file picker.") }
    }

    fun exportSettings(settings: LinkSettings) {
        try { SettingsBackup.validate(settings) }
        catch (e: SetupError) { notice(e.message ?: "Check the connection settings."); return }
        catch (_: Exception) { notice("Check your connection, selected agents and instructions before exporting."); return }
        password(export = true) { secret ->
            work("Encrypting settings…", "Could not export settings. Check the setup and 1 MiB limit.", {
                try { SettingsBackup.seal(settings, secret) } finally { secret.fill('\u0000') }
            }) { data ->
                pending.encrypted = data
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                try { saveFile.launch("OpenBot-Link-$stamp.oblink") }
                catch (_: Exception) {
                    pending.encrypted = null
                    notice("Could not open the file picker.")
                }
            }
        }
    }

    private fun unlock(data: ByteArray) {
        password(export = false) { secret ->
            work("Checking backup…", "Wrong password or invalid backup. Settings unchanged.", {
                try { SettingsBackup.open(data, secret) } finally { secret.fill('\u0000') }
            }) { settings -> confirm(settings) }
        }
    }

    private fun confirm(settings: LinkSettings) {
        val summary = buildString {
            append("OpenBot  ·  ").append(URI(settings.url).authority)
            if (settings.assistant.url.isNotBlank()) append("\nModel  ·  ").append(URI(settings.assistant.url).authority)
            if (settings.bridgeUrl.isNotBlank()) append("\nBridge  ·  ").append(URI(settings.bridgeUrl).authority)
            append("\nAgents  ·  ").append(settings.agents.count { it.enabled }).append(" of ")
                .append(settings.agents.size).append(" enabled")
            append("\n\nThis replaces all settings and keys, including unsaved changes. Only restore your own backup. Servers will stay stopped.")
        }
        dialog = AlertDialog.Builder(activity).setTitle("Import settings?")
            .setMessage(summary).setNegativeButton("Cancel", null)
            .setPositiveButton("Replace settings") { _, _ -> restore(settings) }.show()
    }

    private fun password(export: Boolean, ready: (CharArray) -> Unit) {
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(label: String) = EditText(activity).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            box.addView(this)
        }
        val first = field("Backup password")
        val repeat = if (export) field("Confirm password") else null
        val prompt = AlertDialog.Builder(activity)
            .setTitle(if (export) "Export settings" else "Unlock settings")
            .setMessage(if (export) "Includes all URLs, tokens, agent keys and instructions. Use at least 12 characters. Keep this password separately. Link cannot recover it."
                else "Enter the password you chose when exporting. You can review the backup before importing.")
            .setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton(if (export) "Choose location" else "Review", null)
            .create()
        dialog = prompt
        prompt.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        prompt.setOnDismissListener {
            first.text.clear()
            repeat?.text?.clear()
            if (dialog === prompt) dialog = null
        }
        prompt.show()
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = first.text
            when {
                value.isBlank() || value.length < SettingsBackup.MIN_PASSWORD -> first.error = "Use at least 12 characters."
                repeat != null && !android.text.TextUtils.equals(value, repeat.text) -> repeat.error = "Passwords do not match."
                else -> {
                    val secret = CharArray(value.length) { value[it] }
                    prompt.dismiss()
                    ready(secret)
                }
            }
        }
    }

    fun dismiss() { dialog?.dismiss() }

    private fun <T> work(label: String, failure: String, task: () -> T, done: (T) -> Unit) {
        status(label)
        activity.lifecycleScope.launch {
            val result = try { withContext(Dispatchers.IO) { task() } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice(failure); return@launch }
            finally { status(null) }
            done(result)
        }
    }
}
