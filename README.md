# Local Chat RAG

I usually remember one word from a group chat, like *slides*, but forget who sent the message or which group it was in. I built this Windows app so I could search my exported Messenger chats in one place and read the original exchange.

![Kotlin, Compose Desktop, Ktor, SQLite and optional Ollama](docs/nodescribe/stack.svg)

![Local Chat RAG showing the latest message in the sample group in dark mode](docs/screenshots/latest.png)

## Try it with four messages

If you have the Windows build, extract the entire folder and open **Local Chat RAG.exe**. Keep the folders beside it. Java is included. If you cloned the repo, see [Run from source](#run-from-source).

1. On first launch, enter `Alex` as the display name. You can change it later in **Profile**.
2. Switch to **AI off**. Open **Import**, choose **File**, pick [sample-data/message_1.json](sample-data/message_1.json) from this repo and click **Import**.
3. Select **Project Defense Group** in the sidebar. Try these questions with the sample selected.

| Type this | What to look for |
| --- | --- |
| `search: slides` | The meeting is at 2:00 PM in Room 302. |
| `How many messages did I send?` | Alex sent two of the four messages. |
| `What's the latest message?` | The group switched from MariaDB to SQLite for the local version. |

![Light mode showing two sent messages with AI off](docs/screenshots/count.png)

These edited previews show the sample conversation. Names, initials and the import path are blurred.

## Why I kept the AI switch

I tested this on an i5-7200U laptop with 8 GB of RAM and Intel HD Graphics 620. At one point Task Manager showed over 90% memory usage with IntelliJ open. Closing the IDE and running the app separately made a big difference on my laptop.

That also changed how I tested the app. I wanted the answer to “How many messages did I send?” to stay the same even if I closed Ollama. SQLite handles counts, dates and exact searches. You can use those features without installing a model.

**AI auto** adds a way to ask questions when you don't remember the exact words. The app retrieves relevant parts of the chat and passes them to a local model. That's the retrieval part of retrieval-augmented generation (RAG).

### What worked and what didn't

During one test, I asked for the meeting time and room. The small model couldn't give an answer the app could verify, but the first source had the exact line about Room 302. That's why I kept the original messages one click away.

Try asking `Ano ang pinag-usapan namin kahapon?` in a selected chat. For mixed Ilocano, Filipino and English conversations, I found it more useful to show dated highlights in the speakers' own words. A highlight can miss context. Expand the sources to read the exchange.

## How a question reaches your messages

**Exact search.** Try `search: slides`. The desktop app sends the question to the local API. SQLite returns the matching message about Room 302, even with Ollama closed.

![Exact search travels from Compose Desktop through Ktor and RagEngine to SQLite and returns the matching messages.](docs/nodescribe/search.svg)

**AI auto.** For a question that needs retrieval, the app compares the question embedding with stored chat vectors. It sends the closest excerpts to Ollama with numbered sources. For this kind of answer, the quoted text must appear in the cited excerpt. If that check fails, the app shows the closest excerpts so you can read them yourself.

![RagEngine reads indexed chats from SQLite, uses Ollama to embed the question and request a quote, then checks the source before returning the result.](docs/nodescribe/retrieval.svg)

[View both diagrams without animation](docs/nodescribe/static.md)

## Using your own export

Choose a Messenger JSON file or a folder containing the extracted message files. Set **Profile** to the exact sender name in your export if you want the app to recognize your messages. **Refresh** reloads the local index. To see newer messages, import a newer export.

- The packaged app saves messages and your profile in `%LOCALAPPDATA%\LocalChatRAG\chats.db` by default. The database is unencrypted. **Clear history** clears the questions and answers on screen. Imported messages remain in the database.
- The local server listens on `127.0.0.1:8080`. Other programs on your computer can query it while it runs.
- AI features send message text to the configured Ollama server for indexing and questions. The desktop defaults to local Ollama. Check your endpoint and model before using private conversations.

## Optional local AI

With [Ollama](https://ollama.com/) installed and running, these are the models I used.

```powershell
ollama pull nomic-embed-text
ollama pull qwen2.5:1.5b
```

Switch to **AI auto**. If you imported with AI off, open **Import** and click **Finish AI indexing**. No need to import the files again.

Have a larger chat model installed? Open **Models**, refresh the list and choose one. The suggestion is a rough estimate based on RAM, CPU count and model file size. Changing the chat model leaves the search index intact.

## Run from source

Install JDK 25 and run this in PowerShell from the repo folder. The first build needs internet access for dependencies.

```powershell
.\Start-LocalChatRAG.bat
```

Keep the terminal open while the app runs. After editing the source, add `--rebuild`. The source launcher will use an existing `real-chats.db` in the project root if present.

I used Kotlin, Compose Desktop, Ktor and SQLite. The [developer guide](docs/development.md) covers packaging, tests, the CLI, the local API and how the app checks citations.

## License

[MIT](LICENSE)
