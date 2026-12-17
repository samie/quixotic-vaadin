package org.vaadin.example.vaadin_quixotic.bench;

import java.util.ArrayList;
import java.util.List;

/**
 * The cold/warm sequence, shared by the bench view's "Run cold/warm suite" button and by
 * {@code ChatSpeedBenchIT}, which drive it through the same UI controls. For each prompt size:
 * <ol>
 * <li>load without warm-up, one turn: {@code JVM_COLD} the first time in a JVM, then
 * {@code MODEL_COLD};</li>
 * <li>{@code runs} turns with a fresh context (prompt-cache miss, apart from the system
 * prompt), then {@code runs} turns repeating the prompt: {@code WARM}. The first repeat is
 * still a miss, as the fresh turns before it were tagged; the following ones are cache hits.</li>
 * <li>load with warm-up, one turn: {@code WARMED}.</li>
 * </ol>
 */
public final class BenchSuite {

	/** The UI actions the suite needs. */
	public interface Driver {

		/** Clicks "Load cold" or "Load warmed" and waits until the model is ready. */
		void load(boolean warmUp);

		/** Sends the prompt in the given context mode and waits for the turn to finish. */
		TurnMetrics send(BenchPrompts prompt, ContextMode mode);
	}

	private BenchSuite() {
	}

	public static List<TurnMetrics> run(Driver driver, int runs, List<BenchPrompts> prompts) {
		List<TurnMetrics> results = new ArrayList<>();
		for (BenchPrompts prompt : prompts) {
			driver.load(false);
			results.add(driver.send(prompt, ContextMode.FRESH));
			for (int i = 0; i < runs; i++) {
				results.add(driver.send(prompt, ContextMode.FRESH));
			}
			for (int i = 0; i < runs; i++) {
				results.add(driver.send(prompt, ContextMode.REPEAT));
			}
			driver.load(true);
			results.add(driver.send(prompt, ContextMode.FRESH));
		}
		return results;
	}
}
