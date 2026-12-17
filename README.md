# Local AI in plain Java. No model server, no API keys.

The inference engine and the web UI ship in **one jar**. The models
download on first use. Run it, open a browser, and chat with a thinking LLM,
describe images, transcribe speech, synthesize voice and search by meaning, all on
your machine.

Every model runs **inside your JVM** through [Quixotic AI](https://qxotic.ai)'s `jinfer`,
behind the standard Spring AI interfaces. The UI is written in Java, with
[Vaadin](https://vaadin.com), so there's no separate frontend to build or deploy.


https://github.com/user-attachments/assets/09fcb48d-7441-4bda-a6eb-5ff3c16ef281


## How to test locally

You need Java 25 and the `jdk.incubator.vector` module for full speed.
Clone the repo and run:

```bash
git clone https://github.com/samie/quixotic-vaadin.git
cd quixotic-vaadin
./mvnw            # Windows: mvnw.cmd
```

Open <http://localhost:8080>. The first time you open a view, its model downloads
from Hugging Face. After that it loads from the local cache, offline.

## What's inside this demo

This application implements a few use cases for Java inference.

| View | What it does | Model (runs locally) |
|---|---|---|
| **Chat** | Streaming chat with a thinking model, tool calling and Stop | Qwen3.5-4B |
| **Vision** | Ask questions about an uploaded image | Gemma 4 E2B (multimodal) |
| **Embed** | Rank texts by semantic similarity to a query | Qwen3-Embedding-0.6B |
| **Audio** | Transcribe an uploaded audio file | Gemma 4 E2B (multimodal) |
| **Text to Speech** | Type text, hear it spoken | Inflect-Nano-v2 |
| **Speech to Text** | Record a clip and transcribe it | Parakeet TDT 0.6B v3 |
| **Live Transcribe** | Talk and watch the transcript appear in real time | Parakeet TDT 0.6B v3 |

### See how it feels

For small tasks, a large external model often makes little sense. Instead, running an LLM right next to your
UI and business functions makes both UX and DX better. Try out different models.
Thinking models reason before they answer. The Chat view streams the response and its reasoning live into
the chat.

<img width="1280" height="800" alt="localhost_8080" src="https://github.com/user-attachments/assets/63753a1e-6903-495a-9677-c4e7181f79fc" />

### Spring AI underneath

If you know Spring AI, you already know how to use it. The model is an ordinary
`ChatModel`, so `ChatClient`, tools and chat memory work as usual. Also Vaadin views
are Spring-managed beans:

```java
@Bean
ChatModel chatModel() {
    return JinferChatModel.builder()
            .model("unsloth/Qwen3.5-4B-GGUF:Q4_K_M") // Hugging Face repo:quant, or a local .gguf
            .build();
}

@Route("hello")
public class HelloView extends VerticalLayout {
    public HelloView(ChatModel model) {
        String answer = ChatClient.create(model).prompt()
                .user("Say hello world")
                .call()
                .content();
        add(new Paragraph(answer));
    }
}
```

### Why run models in the JVM?

- **Private by default.** Prompts, images and audio never leave the machine.
- **One deployable.** No sidecar to install, secure, scale or keep in sync. It's a jar.
- **No per-token bill.** Run it as much as you want, offline too.
- **Plain Java tooling.** Debug, profile and test inference like the rest of your code.

## Technical details

### Requirements

- Java 25 with the `jdk.incubator.vector` module. Standard OpenJDK 25 builds include
  it; some JRE and JBR distributions omit it.
- About 3 GB of disk for the chat model, plus the models of the other views you open.
  Each view loads its model lazily, so you only download what you use.

### Architecture

- **Inference:** `jinfer` (`com.qxotic:jinfer-spring-ai`) loads GGUF models and runs
  them in-process, using the Java Vector API for SIMD.
- **Integration:** Spring AI 2.1 interfaces (`ChatModel`, `EmbeddingModel`, speech
  and transcription models), so the app code is provider-neutral.
- **UI:** Vaadin 25.4 in pure Java. Chat uses Vaadin's `AiOrchestrator`, extended with:
  - **Stop** for in-flight generation (`CancelableLLMProvider`)
  - **reasoning display** (`ThinkingChatModel` + `ThinkingPanel`). Vaadin's Spring AI
    provider drops the reasoning that Spring AI streams, so `ThinkingChatModel` takes it
    from the model and `ThinkingPanel` renders it in the Message List.
  - a **date/time tool** the model can call (`DateTimeTools`)
- **Startup:** each view shows Downloading → Loading → Warming up → Ready while its
  model loads in the background. Warm-up runs a short request shaped like the first
  real turn, so the JIT compiles the decode loop and the prompt cache is primed.

### Performance

Qwen3.5-4B (Q4_K_M) chats at roughly **20 tokens/s on an Apple M3 Pro CPU**. To get there:

- **Keep the C2 compiler on.** The Vector API only becomes SIMD code under C2.
  Spring Boot's "optimized launch" and some IDE run configurations add
  `-XX:TieredStopAtLevel=1`, which disables C2 and makes inference 10–20× slower.
  The POM turns optimized launch off, and the app logs a warning if C2 is missing.
- **More speed:** `-Djinfer.threads=<N>` uses all cores, including Apple Silicon
  efficiency cores (about +10%). `-Djinfer.vectorJit=fast` enables a faster Vector API
  path on GraalVM/JVMCI.
- **Running the packaged jar:** pass the same JVM flags the Maven build uses:
  `--add-modules=jdk.incubator.vector --enable-native-access=ALL-UNNAMED`.

### Measuring speed

A test-only `/bench` view (in `src/test/java`, never in the jar) measures time to first
token, prefill and decode tokens/s in a TextField + response setup. It uses the same
provider chain as the Chat view. Each turn is tagged with how warm things were:
`JVM_COLD` (first inference in the JVM), `MODEL_COLD` (freshly loaded, no warm-up),
`WARMED` (loaded with the warm-up turn, as shipped) or `WARM` (a later turn). Prompt-cache
use is tagged too: `miss`, `prefix` or `hit`. Results go to `target/bench/*.csv`.

- **Manually:** run `./mvnw spring-boot:test-run` and open `/bench`. Click *Load cold* or
  *Load warmed*, then send a prompt or a preset, or click *Run cold/warm suite*. For a
  JVM-cold turn, do this before using any other view; restart to measure it again.
- **Automatically:** `./mvnw test -Dbench=true -Dtest=ChatSpeedBenchIT` drives the same
  view without a browser and prints a summary table. Run it alone, so that the JVM is fresh.

Both use `app.chat.*` unless `bench.*` overrides it: `bench.model`, `bench.thinking`,
`bench.max-tokens`, `bench.context-capacity`. The IT also takes `bench.runs`,
`bench.prompts=SHORT,MEDIUM,LONG`, and optional floors `bench.minDecodeTokS` /
`bench.maxTtftMs`. For example:

```
./mvnw test -Dbench=true -Dtest=ChatSpeedBenchIT -Dbench.model=LiquidAI/LFM2.5-350M-GGUF:Q8_0 \
    -Dbench.thinking=false -Dbench.max-tokens=96
```

### Configuration

Everything is in `src/main/resources/application.properties`:

- `app.<view>.model`: the model for each view, as a Hugging Face `repo:quant` reference
  or a local GGUF path. Comment one out to hide that view.
- `app.chat.thinking`: turns the model's reasoning on or off. Off answers faster;
  on shows the Thinking panel. `app.chat.max-reasoning-tokens` caps the reasoning.
- `app.chat.context-capacity`, `app.chat.max-tokens`, `app.chat.temperature`: the
  usual generation settings.

For a much smaller and faster chat model, try `LiquidAI/LFM2.5-350M-GGUF:Q8_0`.

### Model downloads

On first use, `jinfer` fetches the referenced GGUF file(s) from Hugging Face
(ModelScope is also supported) and caches them under a `jinfer/models` folder in
the platform cache directory: `~/.cache/jinfer/models` on Linux,
`~/Library/Caches/jinfer/models` on macOS, `%LOCALAPPDATA%\jinfer\models` on Windows
(honors `XDG_CACHE_HOME` if set). Later runs reuse the cache.

- Override the cache location with the `JINFER_MODELS` environment variable.
- Set `JINFER_OFFLINE=1` (or `-Djinfer.offline=true`) to load from the local cache
  only, without a network fetch.
