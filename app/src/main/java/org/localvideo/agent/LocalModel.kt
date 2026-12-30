package org.localvideo.agent

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File

object LocalModel {
    @Synchronized
    fun generate(context: Context, prompt: String): String {
        val model = File(context.filesDir, "model.litertlm")
        require(model.exists()) { "Import a compatible local model first" }
        val config = EngineConfig(modelPath = model.absolutePath, backend = Backend.CPU(),
            cacheDir = context.cacheDir.path)
        return Engine(config).use { engine ->
            engine.initialize()
            engine.createConversation().use { conversation -> conversation.sendMessage(prompt).toString() }
        }
    }
}
