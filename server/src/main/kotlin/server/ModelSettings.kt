package server

import core.rag.OllamaClient
import kotlinx.serialization.Serializable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*

@Serializable
internal data class ModelOption(val name: String, val bytes: Long)

@Serializable
internal data class ModelMenu(
    val current: String, val models: List<ModelOption>, val ram: Long,
    val recommended: String?, val budget: Long
)

internal fun modelMenu(client: OllamaClient): ModelMenu {
    val models = client.localModels().map { ModelOption(it.name, it.bytes) }
    val os = java.lang.management.ManagementFactory.getOperatingSystemMXBean()
        as? com.sun.management.OperatingSystemMXBean
    val ram = os?.totalMemorySize?.coerceAtLeast(0) ?: 0L
    val budget = modelBudget(ram, Runtime.getRuntime().availableProcessors())
    return ModelMenu(client.chatModel, models, ram, models.lastOrNull { it.bytes <= budget }?.name, budget)
}

// Disk size is a rough proxy. Reserve room for the OS, inference buffers and other apps.
internal fun modelBudget(ram: Long, processors: Int): Long =
    if (processors <= 4) ram / 5 else ram / 3

internal class ModelSettings(private val path: Path) {
    fun save(name: String) {
        Files.createDirectories(path.parent)
        val temp = Files.createTempFile(path.parent, "chat-", ".tmp")
        try {
            Files.writeString(temp, name)
            try {
                Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp, path, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun restore(client: OllamaClient) {
        if (!Files.isRegularFile(path)) return
        try {
            client.selectLocalModel(Files.readString(path).trim())
        } catch (e: Exception) {
            System.err.println("Saved model unavailable. Using ${client.chatModel} for this session.")
        }
    }
}
