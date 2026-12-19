package cli

import core.db.ChatDatabase
import core.rag.MessengerImporter
import core.rag.OllamaClient
import core.rag.RagEngine
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

private data class CliOptions(
    val dbPath: String = "local-chat-rag.db",
    val embedModel: String = "nomic-embed-text",
    val chatModel: String = "qwen2.5:1.5b",
    val topK: Int = 3,
    val windowSize: Int = 3,
    val overlap: Int = 1,
    val threadId: String? = null
)

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        printUsage()
        return
    }

    val command = args[0]
    val (options, positionals) = try {
        parseArgs(args.drop(1))
    } catch (e: IllegalArgumentException) {
        System.err.println("Error: ${e.message}")
        printUsage()
        return
    }

    when (command) {
        "import" -> runImport(options, positionals)
        "ask" -> runAsk(options, positionals)
        "chat" -> runChat(options, positionals)
        else -> {
            System.err.println("Unknown command: $command")
            printUsage()
        }
    }
}

private fun runImport(options: CliOptions, positionals: List<String>) {
    if (positionals.size != 1) {
        System.err.println("Error: 'import' requires a single JSON file path.")
        printUsage()
        return
    }

    val jsonPath = Path.of(positionals.single())
    if (!Files.exists(jsonPath)) {
        System.err.println("Error: file not found: $jsonPath")
        return
    }

    val ollama = OllamaClient(model = options.embedModel, chatModel = options.chatModel)
    ChatDatabase(options.dbPath).use { db ->
        val result = MessengerImporter.importAndIndex(
            path = jsonPath,
            db = db,
            ollamaClient = ollama,
            windowSize = options.windowSize,
            overlap = options.overlap
        )
        println(
            "Indexed '${result.threadId}' into ${options.dbPath} " +
                "(${result.messageCount} messages, ${result.chunkCount} chunks, ${result.embeddingCount} embeddings)."
        )
    }
}

private fun runAsk(options: CliOptions, positionals: List<String>) {
    if (positionals.isEmpty()) {
        System.err.println("Error: 'ask' requires a question.")
        printUsage()
        return
    }

    val question = positionals.joinToString(" ")
    val ollama = OllamaClient(model = options.embedModel, chatModel = options.chatModel)
    ChatDatabase(options.dbPath).use { db ->
        val engine = RagEngine(db, ollama)
        askAndPrint(engine, question, options)
    }
}

private fun runChat(options: CliOptions, positionals: List<String>) {
    if (positionals.isNotEmpty()) {
        System.err.println("Error: 'chat' does not take positional arguments.")
        printUsage()
        return
    }

    val ollama = OllamaClient(model = options.embedModel, chatModel = options.chatModel)
    ChatDatabase(options.dbPath).use { db ->
        val engine = RagEngine(db, ollama)
        println("Local Chat RAG ready (db=${options.dbPath}, embed=${options.embedModel}, chat=${options.chatModel}).")
        println("Type a question, or 'exit' to quit.")

        while (true) {
            print("\nyou> ")
            System.out.flush()
            val line = readlnOrNull() ?: break
            if (line.equals("exit", ignoreCase = true) || line.equals("quit", ignoreCase = true)) break
            if (line.isBlank()) continue
            askAndPrint(engine, line.trim(), options)
        }
    }
}

private fun askAndPrint(engine: RagEngine, question: String, options: CliOptions) {
    val result = engine.ask(
        question = question,
        topK = options.topK,
        threadId = options.threadId
    )
    println("\nassistant> ${result.answer}")

    if (result.sources.isNotEmpty()) {
        println("\nSources:")
        result.sources.forEachIndexed { index, retrieved ->
            val chunk = retrieved.chunk
            val scoreText = String.format(Locale.US, "%.3f", retrieved.score)
            val preview = chunk.chunkText.replace("\n", " / ").take(90)
            println(
                "  [Source ${index + 1}] score=$scoreText | thread=${chunk.threadId} " +
                    "| messages ${chunk.startMessageId}-${chunk.endMessageId} | $preview"
            )
        }
    }
}

private fun parseArgs(rawArgs: List<String>): Pair<CliOptions, List<String>> {
    var options = CliOptions()
    val positionals = mutableListOf<String>()
    var i = 0

    while (i < rawArgs.size) {
        when (val arg = rawArgs[i]) {
            "--db" -> {
                options = options.copy(dbPath = requireValue(rawArgs, i, arg))
                i += 2
            }
            "--model" -> {
                options = options.copy(embedModel = requireValue(rawArgs, i, arg))
                i += 2
            }
            "--chat-model" -> {
                options = options.copy(chatModel = requireValue(rawArgs, i, arg))
                i += 2
            }
            "--top-k" -> {
                options = options.copy(topK = requireInt(requireValue(rawArgs, i, arg), arg))
                i += 2
            }
            "--window" -> {
                options = options.copy(windowSize = requireInt(requireValue(rawArgs, i, arg), arg))
                i += 2
            }
            "--overlap" -> {
                options = options.copy(overlap = requireInt(requireValue(rawArgs, i, arg), arg))
                i += 2
            }
            "--thread" -> {
                options = options.copy(threadId = requireValue(rawArgs, i, arg))
                i += 2
            }
            else -> {
                if (arg.startsWith("--")) {
                    throw IllegalArgumentException("Unknown option: $arg")
                }
                positionals.add(arg)
                i += 1
            }
        }
    }

    return options to positionals
}

private fun requireValue(args: List<String>, index: Int, flag: String): String {
    if (index + 1 >= args.size) {
        throw IllegalArgumentException("Missing value for $flag")
    }
    return args[index + 1]
}

private fun requireInt(value: String, flag: String): Int {
    return value.toIntOrNull()
        ?: throw IllegalArgumentException("Expected integer for $flag, got '$value'")
}

private fun printUsage() {
    println(
        """
        Usage:
          import <path-to-message_1.json> [--db <path>] [--model <embed>] [--window <n>] [--overlap <n>]
          ask <question> [--db <path>] [--top-k <k>] [--thread <id>] [--model <embed>] [--chat-model <model>]
          chat [--db <path>] [--top-k <k>] [--thread <id>] [--model <embed>] [--chat-model <model>]
        """.trimIndent()
    )
}