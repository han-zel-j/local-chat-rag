package desktop

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import javax.swing.JOptionPane
import kotlin.system.exitProcess

/** Entry point for the Windows app image. Source launches still use MainKt. */
object WindowsLauncher {
    @JvmStatic
    fun main(args: Array<String>) {
        val checkOnly = args.contentEquals(arrayOf("--smoke-test"))
        try {
            val home = Path.of(System.getProperty("java.home"))
            val server = home.parent.resolve("server")
            val folder = Path.of(requireNotNull(System.getenv("LOCALAPPDATA")), "LocalChatRAG")
            val db = System.getenv("RAG_DB_PATH")?.takeIf { it.isNotBlank() }?.let {
                Path.of(it).toAbsolutePath().also { file ->
                    check(Files.isRegularFile(file)) { "RAG_DB_PATH must point to an existing database." }
                }
            } ?: Files.createDirectories(folder).resolve("chats.db")
            try {
                ServerSocket().use { it.bind(InetSocketAddress("127.0.0.1", 8080)) }
            } catch (_: java.io.IOException) {
                error("Port 8080 is busy. Close any other instance of Local Chat RAG and retry.")
            }
            val backend = ProcessBuilder(
                home.resolve("bin/javaw.exe").toString(), "--enable-native-access=ALL-UNNAMED",
                "-cp", server.toString() + java.io.File.separator + "*", "server.ServerAppKt", "--db", db.toString()
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(if (checkOnly) ProcessBuilder.Redirect.INHERIT else ProcessBuilder.Redirect.DISCARD).start()
            fun stop() {
                backend.destroy()
                if (!backend.waitFor(3, TimeUnit.SECONDS)) backend.destroyForcibly()
            }
            Runtime.getRuntime().addShutdownHook(Thread { stop() })
            try {
                val api = RagApiClient()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
                while (true) {
                    check(backend.isAlive) { "The local server stopped. Check database access and port 8080." }
                    val health = runCatching { api.getHealth() }.getOrNull()
                    if (health != null) {
                        check(health.status == "ok" && health.dbPath == db.toString() && backend.isAlive) {
                            "Could not verify the local database."
                        }
                        break
                    }
                    check(System.nanoTime() < deadline) { "The local server did not become ready in time." }
                    Thread.sleep(300)
                }
                if (checkOnly) {
                    api.getThreads()
                    api.readProfile()
                    check(javax.imageio.ImageIO.read(WindowsLauncher::class.java.getResource("/app-icon.png")) != null)
                } else desktop.main()
            } finally {
                stop()
            }
        } catch (e: Exception) {
            if (checkOnly) e.printStackTrace() else JOptionPane.showMessageDialog(null, e.message ?: "Launch failed.",
                "Local Chat RAG", JOptionPane.ERROR_MESSAGE)
            exitProcess(1)
        }
    }
}
