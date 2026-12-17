package org.vaadin.example.vaadin_quixotic.bench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import com.vaadin.browserless.BrowserlessApplicationContext;
import com.vaadin.browserless.BrowserlessUIContext;
import com.vaadin.browserless.SpringBrowserlessApplicationContext;

/**
 * Measures chat speed with a real model through the {@code /bench} view, typing into its
 * TextField and clicking its buttons without a browser. Runs {@link BenchSuite}: a JVM-cold
 * turn, model-cold turns, warm turns with prompt-cache misses and hits, and turns on a model
 * loaded with warm-up. Prints a summary table and writes {@code target/bench/*.csv}.
 * <p>
 * Opt-in, because it downloads and runs a real model. Run it alone, so that the JVM is fresh
 * and the first turn really is JVM-cold:
 *
 * <pre>
 * ./mvnw test -Dbench=true -Dtest=ChatSpeedBenchIT
 * ./mvnw test -Dbench=true -Dtest=ChatSpeedBenchIT -Dbench.model=LiquidAI/LFM2.5-350M-GGUF:Q8_0 \
 *     -Dbench.thinking=false -Dbench.max-tokens=128 -Dbench.runs=2 -Dbench.prompts=SHORT,LONG
 * </pre>
 *
 * Only sanity is asserted, as speed depends on the hardware. Optional floors:
 * {@code -Dbench.minDecodeTokS=15} (warm decode) and {@code -Dbench.maxTtftMs=2000} (warm
 * short prompt).
 * <p>
 * Not covered: browser rendering and push latency. Timings are taken on the inference thread,
 * where they would be the same with a browser attached.
 */
@Tag("bench")
@EnabledIfSystemProperty(named = "bench", matches = "true")
@SpringBootTest(properties = {
		"vaadin.launch-browser=false",
		"spring.autoconfigure.exclude="
				+ "com.qxotic.jinfer.spring.ai.autoconfigure.JinferChatAutoConfiguration,"
				+ "com.qxotic.jinfer.spring.ai.autoconfigure.JinferEmbeddingAutoConfiguration,"
				+ "com.qxotic.jinfer.spring.ai.autoconfigure.JinferSpeechAutoConfiguration,"
				+ "com.qxotic.jinfer.spring.ai.autoconfigure.JinferTranscriptionAutoConfiguration,"
				+ "com.qxotic.jinfer.spring.ai.autoconfigure.JinferRerankAutoConfiguration"
})
class ChatSpeedBenchIT {

	private static final Duration LOAD_TIMEOUT = Duration.ofMinutes(20);
	private static final Duration TURN_TIMEOUT = Duration.ofMinutes(10);

	@Autowired
	private ApplicationContext applicationContext;

	@Autowired
	private BenchModels models;

	private BrowserlessApplicationContext app;
	private BenchUser user;

	@BeforeEach
	void openBench() {
		assertTrue(models.isConfigured(), "Set app.chat.model or -Dbench.model");
		models.ensureDownloaded();
		app = SpringBrowserlessApplicationContext.create(applicationContext, ChatBenchView.class);
		BrowserlessUIContext window = app.newUser().newWindow();
		window.navigate(ChatBenchView.class);
		user = new BenchUser(window, models);
	}

	@AfterEach
	void close() {
		app.close();
		models.unload();
	}

	@Test
	@Timeout(value = 3, unit = TimeUnit.HOURS)
	void coldAndWarmTurnsAreMeasuredThroughTheChatUi() {
		List<TurnMetrics> turns = BenchSuite.run(user, Integer.getInteger("bench.runs", 2), prompts());

		System.out.println("\nChat speed bench, " + models.modelRef() + "\n" + BenchReport.summaryTable(turns)
				+ "CSV: " + BenchReport.file().toAbsolutePath() + "\n");

		assertEquals(Temperature.JVM_COLD, turns.getFirst().temperature(),
				"The first turn must be JVM-cold; run this test class alone (-Dtest=ChatSpeedBenchIT)");
		Set<Temperature> seen = turns.stream().map(TurnMetrics::temperature)
				.collect(Collectors.toCollection(() -> EnumSet.noneOf(Temperature.class)));
		assertEquals(EnumSet.allOf(Temperature.class), seen);
		for (TurnMetrics turn : turns) {
			assertNull(turn.error(), turn::summary);
			assertTrue(turn.outTok() > 0 && turn.ttftMs() > 0 && turn.enginePrefillMs() >= 0, turn::summary);
		}
		assertWarmFloors(turns);
	}

	private static void assertWarmFloors(List<TurnMetrics> turns) {
		List<TurnMetrics> warm = turns.stream().filter(t -> t.temperature() == Temperature.WARM).toList();
		String minDecode = System.getProperty("bench.minDecodeTokS");
		if (minDecode != null && !minDecode.isBlank()) {
			double median = BenchReport.median(warm, TurnMetrics::decodeTokS);
			assertTrue(median >= Double.parseDouble(minDecode), "Warm decode median " + median + " tok/s");
		}
		String maxTtft = System.getProperty("bench.maxTtftMs");
		if (maxTtft != null && !maxTtft.isBlank()) {
			double median = BenchReport.median(warm.stream()
					.filter(t -> t.prompt().equals(BenchPrompts.SHORT.label())).toList(), TurnMetrics::ttftMs);
			assertTrue(median <= Double.parseDouble(maxTtft), "Warm short-prompt TTFT median " + median + " ms");
		}
	}

	private static List<BenchPrompts> prompts() {
		String names = System.getProperty("bench.prompts", "");
		return names.isBlank() ? List.of(BenchPrompts.values())
				: Arrays.stream(names.split(",")).map(String::trim).map(BenchPrompts::valueOf).toList();
	}

	/** The person running the bench: clicks its buttons and types into its prompt field. */
	private static final class BenchUser implements BenchSuite.Driver {
		private final BrowserlessUIContext window;
		private final BenchModels models;

		BenchUser(BrowserlessUIContext window, BenchModels models) {
			this.window = window;
			this.models = models;
		}

		@Override
		public void load(boolean warmUp) {
			window.findButton().withText(warmUp ? "Load warmed" : "Load cold").click();
			waitUntil(LOAD_TIMEOUT, "the model to load", () -> {
				BenchModels.Loaded loaded = models.current();
				if (loaded != null && loaded.ready().isCompletedExceptionally()) {
					fail("Model failed to load: " + loaded.service().statusMessage());
				}
				return window.findButton().withText("Send").component().isEnabled();
			});
		}

		@Override
		public TurnMetrics send(BenchPrompts prompt, ContextMode mode) {
			int before = window.findGrid(TurnMetrics.class).size();
			window.findSelect(ContextMode.class).withLabel("Context").selectItem(mode.label());
			window.findTextField().withLabel("Prompt").setValue(prompt.text());
			window.findButton().withText("Send").click();
			waitUntil(TURN_TIMEOUT, "the turn to finish",
					() -> window.findGrid(TurnMetrics.class).size() > before);
			var grid = window.findGrid(TurnMetrics.class);
			return grid.getRow(grid.size() - 1);
		}

		/**
		 * Polls with round trips: the test thread holds the session lock, so the view's
		 * {@code ui.access} updates from the inference thread run only on a round trip. The
		 * measured timings are taken on the inference thread and are not delayed by this.
		 */
		private void waitUntil(Duration timeout, String what, BooleanSupplier condition) {
			long deadline = System.nanoTime() + timeout.toNanos();
			while (true) {
				window.roundTrip();
				if (condition.getAsBoolean()) {
					return;
				}
				if (System.nanoTime() > deadline) {
					fail("Timed out after " + timeout + " waiting for " + what);
				}
				try {
					Thread.sleep(50);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					fail("Interrupted waiting for " + what);
				}
			}
		}
	}
}
