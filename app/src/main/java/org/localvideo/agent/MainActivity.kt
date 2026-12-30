package org.localvideo.agent

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var layout: LinearLayout
    private lateinit var status: TextView
    private lateinit var topic: EditText
    private lateinit var script: EditText
    private lateinit var caption: EditText
    private lateinit var filename: EditText
    private lateinit var workflow: EditText
    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            if (::status.isInitialized) status.text = AgentService.status
            handler.postDelayed(this, 700)
        }
    }
    private fun field(hint: String, multiline: Boolean = true): EditText {
        val e = EditText(this)
        e.hint = hint
        e.inputType = InputType.TYPE_CLASS_TEXT or
            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multiline) { e.minLines = 3; e.gravity = android.view.Gravity.TOP }
        layout.addView(e)
        return e
    }
    private fun button(label: String, action: () -> Unit) {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { action() }
        layout.addView(b)
    }
    private fun label(s: String) {
        val t = TextView(this)
        t.text = s
        t.textSize = 17f
        t.setPadding(0, 18, 0, 4)
        layout.addView(t)
    }
    private fun message(s: String) {
        if (!isFinishing) AlertDialog.Builder(this).setMessage(s).setPositiveButton("OK", null).show()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this)
        layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        val pad = (16 * resources.displayMetrics.density).toInt()
        layout.setPadding(pad, pad, pad, pad)
        scroll.addView(layout)
        setContentView(scroll)
        label("Local Video Agent")
        status = TextView(this)
        layout.addView(status)
        button("Enable action service") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        label("1 · Teach a workflow")
        button("Record actions") {
            val service = AgentService.instance
            if (service == null) { message("Enable the action service first."); return@button }
            AlertDialog.Builder(this)
                .setMessage("Record only the apps and actions you want to replay. Do not enter passwords or private data. Click labels may be saved. Typed text is replaced with a script placeholder. Return here to finish.")
                .setPositiveButton("Start") { _, _ ->
                    service.record()
                    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.setNegativeButton("Cancel", null).show()
        }
        button("Finish recording") {
            AgentService.instance?.finishRecord()
            workflow.setText(AgentService.load(this, "workflow", "[]"))
        }
        label("2 · Local model (optional)")
        button("Import .litertlm model") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            startActivityForResult(i, 10)
        }
        topic = field("Topic / নির্দেশনা", false)
        button("Generate script locally") { generate(false) }
        script = field("Script")
        button("Generate caption locally") { generate(true) }
        caption = field("Caption")
        filename = field("Downloaded video filename", false)
        label("3 · Saved workflow")
        workflow = field("Workflow JSON")
        workflow.minLines = 8
        workflow.setText(AgentService.load(this, "workflow", "[]"))
        button("Save workflow") {
            try {
                val json = org.json.JSONArray(workflow.text.toString())
                AgentService.save(this, "workflow", json.toString(2))
                message("Saved.")
            } catch (e: Exception) { message("Invalid JSON: " + e.message) }
        }
        button("Run saved workflow") {
            val service = AgentService.instance
            if (service == null) { message("Enable the action service first."); return@button }
            val json = workflow.text.toString()
            try { org.json.JSONArray(json) } catch (e: Exception) {
                message("Invalid workflow JSON."); return@button
            }
            AlertDialog.Builder(this)
                .setMessage("Run the displayed steps in other apps? Recorded clicks may publish content. Review the workflow first and make sure the correct accounts are open.")
                .setPositiveButton("Run") { _, _ ->
                    AgentService.save(this, "workflow", json)
                    service.runWorkflow(json, mapOf("topic" to topic.text.toString(),
                        "script" to script.text.toString(), "caption" to caption.text.toString(),
                        "filename" to filename.text.toString()))
                    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.setNegativeButton("Cancel", null).show()
        }
        button("STOP") { AgentService.instance?.stop() }
    }
    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { io.shutdown(); super.onDestroy() }
    @Deprecated("Legacy activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != 10 || resultCode != RESULT_OK) return
        status.text = "Copying model..."
        io.execute {
            val target = File(filesDir, "model.litertlm")
            val temp = File(filesDir, "model.tmp")
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Cannot read file")
                require(temp.length() > 1000) { "Model file is too small" }
                if (!temp.renameTo(target)) error("Cannot save model")
                runOnUiThread { message("Model imported.") }
            } catch (e: Exception) {
                temp.delete()
                runOnUiThread { message("Import failed: " + e.message) }
            }
        }
    }
    private fun generate(isCaption: Boolean) {
        val model = File(filesDir, "model.litertlm")
        if (!model.exists()) { message("Import a compatible .litertlm model first."); return }
        val subject = topic.text.toString()
        val currentScript = script.text.toString()
        val prompt = if (isCaption)
            "Write a concise Bengali social media caption and relevant hashtags for this video. Return only the caption. Video script: " + currentScript
        else
            "Write a clear original Bengali script for a 60-second short video. Include a hook and a concise ending. Return only the script. Topic: " + subject
        status.text = "Generating locally..."
        io.execute {
            try {
                val result = LocalModel.generate(this, prompt)
                runOnUiThread { if (isCaption) caption.setText(result) else script.setText(result) }
            } catch (e: Exception) {
                runOnUiThread { message("Model could not run: " + e.message) }
            } catch (e: LinkageError) {
                runOnUiThread { message("Model runtime unavailable on this device: " + e.message) }
            }
        }
    }
}
