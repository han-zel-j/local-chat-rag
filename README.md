# local-chat-rag

A privacy-first, local-only RAG search engine for Messenger chat exports built with **Kotlin**, **Compose Multiplatform**, **Ktor**, and **SQLite**.

> Search past chat threads using natural language with a local LLM + RAG pipeline—zero cloud APIs, complete with source message citations.

## Why?
Standard chat search only matches exact keywords, and cloud AI assistants send your private conversations to remote servers. `local-chat-rag` keeps every message, chunk, and vector embedding strictly on your device.

## Architecture

```text
[ Messenger JSON Export ]
          │
          ▼
  (1. Ingestion & Chunking)
  Groups messages into rolling 6-message windows (2-message overlap)
  so replies keep their conversational context.
          │
          ▼
  (2. Local Embedding Model) ◄──── Ollama (e.g., nomic-embed-text)
  Turns each chunk into a vector (float array).
          │
          ▼
  (3. SQLite Database)
  Stores raw messages, chunks, and vector embeddings
  (mapped back to exact message IDs for citations).
          │
          ▼
  (4. Ktor Local API)  ◄────────►  (5. Compose Multiplatform UI)
  • Embeds user question            • Natural-language search bar
  • Runs cosine similarity          • Synthesized local LLM answer
  • Feeds top-K chunks to LLM       • Clickable source message bubbles