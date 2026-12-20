-- 1. Raw imported Messenger messages
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    thread_id TEXT NOT NULL,
    sender_name TEXT NOT NULL,
    content TEXT NOT NULL,
    timestamp_ms INTEGER NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_messages_dedup
ON messages (thread_id, sender_name, content, timestamp_ms);

-- 2. Contextual chunks (rolling window of 6 messages, 2-message overlap)
CREATE TABLE IF NOT EXISTS message_chunks (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    thread_id TEXT NOT NULL,
    start_message_id INTEGER NOT NULL,
    end_message_id INTEGER NOT NULL,
    chunk_text TEXT NOT NULL,
    FOREIGN KEY (start_message_id) REFERENCES messages(id),
    FOREIGN KEY (end_message_id) REFERENCES messages(id)
);

CREATE INDEX IF NOT EXISTS idx_chunks_thread_id
ON message_chunks (thread_id);

-- 3. Vector embeddings linked back to each chunk
CREATE TABLE IF NOT EXISTS chunk_embeddings (
    chunk_id INTEGER PRIMARY KEY,
    embedding_json TEXT NOT NULL,
    model_name TEXT NOT NULL,
    FOREIGN KEY (chunk_id) REFERENCES message_chunks(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS pending_index (
    thread_id TEXT PRIMARY KEY,
    window_size INTEGER NOT NULL,
    overlap INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS desktop_profile (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    display_name TEXT NOT NULL
);
