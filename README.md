# local-chat-rag

A lightweight, fully local Retrieval-Augmented Generation (RAG) engine written in Kotlin for indexing and querying private Facebook Messenger JSON exports. Chats, SQLite embeddings, and LLM inference stay on your machine via Ollama.

## Architecture

Multi-module Gradle project (Kotlin `2.5.0`, Gradle `9.8.1`, JDK `25`):

- **`:core`** — Reusable RAG library:
  - SQLite persistence (`ChatDatabase`, `/db/schema.sql`) with unique message deduplication and cascading chunk/embedding cleanup
  - Messenger JSON importer (`MessengerImporter`) with Meta UTF-8 mojibake repair, `thread_path`-based thread IDs, recursive multi-file folder merging (`message_1.json`, `message_2.json`, ...), and batched embeddings
  - Rolling-window chunking (`ChatChunker`) and cosine similarity ranking (`VectorMath`)
  - Zero-dependency Ollama HTTP client (`OllamaClient` via `java.net.http.HttpClient`) for `/api/embed` and `/api/chat`
  - Grounded Q&A orchestrator (`RagEngine`) with numbered source citations
- **`:cli`** — Interactive command-line interface (`import`, `ask`, `chat`)
- **`:server`** — Local loopback HTTP API (`127.0.0.1:8080`) built with Ktor `3.6.3` (`CIO` engine)

## Prerequisites

- **JDK 25**
- **[Ollama](https://ollama.com/)** running locally at `http://localhost:11434`

Pull the default models (sized for ~8 GB RAM / CPU-only laptops):

```powershell
ollama pull nomic-embed-text   # Embeddings (274 MB)
ollama pull qwen2.5:1.5b       # Local chat model (986 MB)
```

*(If memory is tight, pass a smaller model such as `llama3.2:1b` via `--chat-model`.)*

## Build & Test

Run all offline unit tests and build every module (no Ollama required):

```powershell
.\gradlew.bat :core:test :cli:build :server:build
```

Run the live integration tests against your local Ollama instance:

```powershell
$env:RUN_OLLAMA_TESTS = "true"
.\gradlew.bat :core:test --rerun
Remove-Item Env:RUN_OLLAMA_TESTS
```

## Standalone Launchers (`installDist`)

Generate standalone `.bat` (and Unix shell) launchers to skip Gradle startup overhead:

```powershell
.\gradlew.bat :cli:installDist :server:installDist
```

Run them from the repository root so default relative paths (`local-chat-rag.db`, `sample-data/`) resolve there, or pass `--db <path>`.

### CLI (`cli.bat`)

```powershell
# Import a single export file or an entire Messenger folder recursively
.\cli\build\install\cli\bin\cli.bat import sample-data

# Ask a single grounded question
.\cli\build\install\cli\bin\cli.bat ask "What time and room is the defense prep meeting?"

# Start an interactive chat session (type 'exit' to quit)
.\cli\build\install\cli\bin\cli.bat chat
```

*(Or run via Gradle with `.\gradlew.bat :cli:run --console=plain -q --args="..."`.)*

**CLI Commands & Flags**

| Command | Usage |
| --- | --- |
| `import` | `import <path-to-json-or-folder> [--db <path>] [--model <embed>] [--window <n>] [--overlap <n>] [--reindex]` |
| `ask` | `ask <question> [--db <path>] [--top-k <k>] [--min-score <score>] [--thread <id>] [--model <embed>] [--chat-model <model>]` |
| `chat` | `chat [--db <path>] [--top-k <k>] [--min-score <score>] [--thread <id>] [--model <embed>] [--chat-model <model>]` |

Defaults: `--db local-chat-rag.db`, `--model nomic-embed-text`, `--chat-model qwen2.5:1.5b`, `--top-k 3`, `--min-score 0.0`, `--window 3`, `--overlap 1`.

Re-importing unchanged files skips re-embedding automatically. Use `--reindex` to force rebuilding chunks and embeddings.

### Local API Server (`server.bat`)

```powershell
.\server\build\install\server\bin\server.bat
```

Optional flags: `--host` (`127.0.0.1`), `--port` (`8080`), `--db` (`local-chat-rag.db`), `--model` (`nomic-embed-text`), `--chat-model` (`qwen2.5:1.5b`), `--ollama-url` (`http://localhost:11434`).

*(Note: Ktor logs a harmless `No SLF4J providers were found` notice on startup because no logging backend is bundled.)*

**Endpoints**

| Method & Path | Request Body | Response |
| --- | --- | --- |
| `GET /health` | — | `{ status, dbPath, embedModel, chatModel }` |
| `GET /threads` | — | `[{ threadId, messageCount, chunkCount, firstTimestampMs, lastTimestampMs }]` |
| `POST /import` | `{ path, windowSize?, overlap?, forceReindex? }` | `{ results: [...], totalThreads, totalNewMessages, totalEmbeddings, skippedCount }` |
| `POST /ask` | `{ question, topK?, minScore?, threadId? }` | `{ question, answer, sources: [{ threadId, startMessageId, endMessageId, chunkText, modelName, score }] }` |

Example PowerShell requests:

```powershell
Invoke-RestMethod -Uri "[http://127.0.0.1:8080/health](http://127.0.0.1:8080/health)" | ConvertTo-Json
Invoke-RestMethod -Uri "[http://127.0.0.1:8080/threads](http://127.0.0.1:8080/threads)" | ConvertTo-Json

$importBody = @{ path = "sample-data/message_1.json" } | ConvertTo-Json
Invoke-RestMethod -Uri "[http://127.0.0.1:8080/import](http://127.0.0.1:8080/import)" -Method Post -ContentType "application/json" -Body $importBody | ConvertTo-Json -Depth 4

$askBody = @{ question = "What time and room is the defense prep meeting?"; topK = 2 } | ConvertTo-Json
Invoke-RestMethod -Uri "[http://127.0.0.1:8080/ask](http://127.0.0.1:8080/ask)" -Method Post -ContentType "application/json" -Body $askBody | ConvertTo-Json -Depth 4
```

Error responses return `{ "error": "..." }` with `400` (invalid JSON or parameters), `404` (missing path), `422` (unparseable Messenger JSON), or `502` (Ollama error or unreachable).

## Privacy & Export Notes

- The API server binds to `127.0.0.1` by default so private chat data stays local.
- Local SQLite files (`*.db`, `*.db-wal`, `*.db-shm`) are listed in `.gitignore`.
- Standard Meta JSON exports exclude end-to-end encrypted Messenger threads (those require a separate encrypted backup download).
- Avoid setting `--min-score` / `minScore` too aggressively—neighboring topics (e.g., meetings vs. exams) can score around `0.5–0.65` with `nomic-embed-text`, and the strict system prompt prevents hallucinating unsupported answers.