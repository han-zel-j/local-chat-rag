# Building and testing Local Chat RAG

[Back to the README](../README.md)

I use the batch launcher while working on the app and the packaged executable when testing what someone else will download. Run the commands below from the project root in PowerShell. Close the desktop app before starting a separate server on port 8080.

## Build a Windows app folder

Close the source app first. On Windows with JDK 25, run the following from the project root in PowerShell.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\Build-Windows.ps1
```

Open the printed folder under `build/windows/<timestamp>/Local Chat RAG` and run `Local Chat RAG.exe`. Keep the whole folder together when copying or zipping it. It includes Java and the local server. Users can search without installing Java, Gradle or Ollama. AI features require a separate Ollama installation and models.

The packaged app uses `%LOCALAPPDATA%\LocalChatRAG\chats.db` by default. It ignores the source checkout's legacy database and name file. To open an existing database, set `RAG_DB_PATH` to its absolute path before launching. Only run one instance at a time.

### Storage and upgrades

New Windows launches create `%LOCALAPPDATA%\LocalChatRAG\chats.db`. The source launcher prefers an existing `real-chats.db` in the project root for compatibility. Set `RAG_DB_PATH` to an existing database to override both. The selected database stores the profile name. Until a profile is saved, the server accepts `RAG_OWNER_NAME` or the launcher's legacy name file for the original database.

After source updates, run `.\Start-LocalChatRAG.bat --rebuild` from PowerShell. Normal launches reuse the staged runtime. Keep chat databases and export folders outside version control. Ignore rules only cover common filenames. Check staged files before publishing.

## Architecture

Multi-module Gradle project (Kotlin `2.5.0`, Gradle `9.8.1`, JDK `25`):

- **`:desktop`** - Compose Desktop app with per-chat history, light and dark themes and local model selection.

- **`:core`** — Reusable RAG library:
  - SQLite persistence (`ChatDatabase`, `/db/schema.sql`) with unique message deduplication and cascading chunk/embedding cleanup
  - Messenger JSON importer (`MessengerImporter`) with Meta UTF-8 mojibake repair, `thread_path`-based thread IDs, recursive multi-file folder merging (`message_1.json`, `message_2.json`, ...), and batched embeddings
  - Rolling-window chunking (`ChatChunker`) and cosine similarity ranking (`VectorMath`)
  - Zero-dependency Ollama HTTP client (`OllamaClient` via `java.net.http.HttpClient`) for `/api/embed` and `/api/chat`
  - Grounded Q&A orchestrator (`RagEngine`) with numbered source citations
- **`:cli`** — Interactive command-line interface (`import`, `ask`, `chat`)
- **`:server`** — Local loopback HTTP API (`127.0.0.1:8080`) built with Ktor `3.6.3` (`CIO` engine)

## Checking answers against your messages

With AI enabled, a dated summary such as `What did we discuss with Alex yesterday?` or `Ano ang napag-usapan namin ni Alex kahapon?` shows up to four highlights in chronological order. The model suggests line numbers. The app favors distinct messages across the beginning, middle and end of the available transcript, skipping common greetings and acknowledgments when possible. SQLite supplies the original words, sender and time. Expand the numbered sources for context. Highlights preserve mixed languages and do not translate the conversation.

The summary considers up to 40 recent messages within a 4,800-character transcript budget. The heading reports coverage. If selection fails, the app samples original messages from across the available transcript.

For general AI questions, the app checks that the answer quotes a passage from its cited search result. If that check fails, it shows retrieved excerpts instead. A matching quote can still miss context or be irrelevant. Check the original exchange before relying on it.

## Using the desktop without Ollama

Click **AI auto** to switch to **AI off**. The desktop remembers the setting. Imports, counts, date filters and message search use SQLite. Type `search: meeting` to find a literal phrase in the selected conversation or all chats. Results show up to ten recent matches. With AI off, a daily summary request shows original messages instead. Selecting a model switches AI back to auto.

In **AI auto**, the app tries Ollama when needed. If a model request fails, the app can show matching messages or transcript excerpts. A natural-language question may have no literal matches, so try a short phrase. The model picker and saved model validation can still check Ollama metadata.

If embeddings are unavailable or AI is off, new messages are saved locally and the affected conversations are queued. When Ollama and the embedding model are ready, switch to **AI auto**, open **Import** and select **Finish AI indexing**. The server uses saved messages. You do not need the original export. Until indexing finishes, searches covering pending chats use literal matching to avoid incomplete AI results.

## Choosing a desktop chat model

Open **Models**, select an installed local chat model, and click **Use model**. Use **Refresh models** after installing a model in Ollama. The picker checks for completion support and skips remote, embedding-only and unverified entries. It does not download anything. The embedding model and existing search index stay unchanged.

The suggestion uses the largest installed model file under a rough budget of one fifth of total RAM on systems with up to four logical CPUs, or one third on larger systems. It cannot predict quality or speed and does not account for GPU memory, current load or context length. Try a smaller model if responses are slow.

The server saves the name in `~/.local-chat-rag/chat-model.txt`. At startup, an explicit `--chat-model` takes priority. If the saved choice cannot be verified, the server uses its default for that session. Start Ollama and reopen **Models** to select it again.

## Prerequisites

- **JDK 25**
- **[Ollama](https://ollama.com/)** for AI features and CLI embedding, running locally at `http://localhost:11434`

Pull the default models (sized for ~8 GB RAM / CPU-only laptops):

```powershell
ollama pull nomic-embed-text   # Embeddings (274 MB)
ollama pull qwen2.5:1.5b       # Local chat model (986 MB)
```

*(If memory is tight, pass a smaller model such as `llama3.2:1b` via `--chat-model`.)*

## Build & Test

Run the core tests and build the CLI and server (no Ollama required):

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
| `GET /health` | — | `{ status, dbPath, embedModel, chatModel, pending?, needsSetup? }` |
| `GET /threads` | — | `[{ threadId, messageCount, chunkCount, firstTimestampMs, lastTimestampMs }]` |
| `POST /import` | `{ path, windowSize?, overlap?, forceReindex?, searchOnly? }` | `{ results: [...], totalThreads, totalNewMessages, totalEmbeddings, skippedCount, deferred? }` |
| `POST /ask` | `{ question, topK?, minScore?, threadId?, searchOnly? }` | `{ question, answer, sources: [{ threadId, startMessageId, endMessageId, chunkText, modelName, score }] }` |
| `GET /models` | - | Installed chat models, current selection and memory estimate |
| `POST /models` | Model name as plain text | Selected chat model |
| `GET /profile` | - | Saved display name |
| `POST /profile` | Display name as plain text | Save status |
| `POST /index-pending` | - | Indexing status |

Send the `X-Local-Chat: desktop` header for both profile calls and for changes to the model or pending index. The header identifies the desktop client. Any local program can set it.

Example PowerShell requests:

```powershell
Invoke-RestMethod -Uri "http://127.0.0.1:8080/health" | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:8080/threads" | ConvertTo-Json

$importBody = @{ path = "sample-data/message_1.json" } | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:8080/import" -Method Post -ContentType "application/json" -Body $importBody | ConvertTo-Json -Depth 4

$askBody = @{ question = "What time and room is the defense prep meeting?"; topK = 2 } | ConvertTo-Json
Invoke-RestMethod -Uri "http://127.0.0.1:8080/ask" -Method Post -ContentType "application/json" -Body $askBody | ConvertTo-Json -Depth 4
```

Error responses return `{ "error": "..." }` with `400` (invalid JSON or parameters), `404` (missing path), `422` (unparseable Messenger JSON), or `502` (Ollama error or unreachable).

## Before I share a build

Use the sample chat for screenshots. Check the Import field, profile initials, thread names and sender names before posting.

`Build-Windows.ps1` checks the new app folder for common database and export filenames and checks the resources inside the project jars. To check an existing build, run the following with the folder that contains the executable.

```powershell
.\Check-WindowsRelease.ps1 -AppFolder '.\build\windows\<timestamp>\Local Chat RAG'
```

This checks filenames. It cannot tell whether a screenshot, a renamed file or a line of code contains a private message. Review `git diff --cached` before committing, and zip only the freshly built app folder.
