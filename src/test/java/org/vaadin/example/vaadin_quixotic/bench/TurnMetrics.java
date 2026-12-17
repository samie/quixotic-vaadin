package org.vaadin.example.vaadin_quixotic.bench;

import java.time.Instant;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Timings and token counts of one chat turn. App-side times run from the Send click and are
 * taken on the inference thread, so a slow UI update doesn't distort them; engine-side times
 * are jinfer's own ({@code JinferUsage.promptNanos} and {@code predictedNanos}). A time of -1
 * means that point was never reached.
 *
 * @param queueNanos         Send click to the model's stream being subscribed
 * @param ttftNanos          Send click to the first token, reasoning or answer
 * @param ttfaNanos          Send click to the first answer token (after any reasoning)
 * @param streamNanos        first token to last token
 * @param totalNanos         Send click to the end of the turn
 * @param restoredTok        prompt tokens jinfer restored from its prompt cache instead of prefilling
 * @param enginePrefillNanos jinfer's prefill time
 * @param engineDecodeNanos  jinfer's decode time
 */
public record TurnMetrics(Instant time, String model, Temperature temperature, int turnOnModel,
		String prompt, ContextMode context, boolean thinking,
		long queueNanos, long ttftNanos, long ttfaNanos, long streamNanos, long totalNanos,
		int inTok, int restoredTok, int outTok, int reasoningTok, String cacheTier,
		long enginePrefillNanos, long engineDecodeNanos, String error) {

	/**
	 * How much of the prompt jinfer reused from its prompt cache: {@code hit} (90% or more),
	 * {@code prefix} (some, typically the system prompt and tools) or {@code miss}. The cache
	 * tier alone doesn't tell these apart.
	 */
	public String cacheUse() {
		if (restoredTok <= 0 || inTok <= 0) {
			return "miss";
		}
		return restoredTok >= 0.9 * inTok ? "hit" : "prefix";
	}

	public double ttftMs() {
		return ms(ttftNanos);
	}

	public double ttfaMs() {
		return ms(ttfaNanos);
	}

	public double totalMs() {
		return ms(totalNanos);
	}

	public double enginePrefillMs() {
		return ms(enginePrefillNanos);
	}

	/** Prompt tokens actually prefilled (not restored from cache) per second of jinfer's prefill time. */
	public double prefillTokS() {
		return rate(inTok - restoredTok, enginePrefillNanos);
	}

	/** Output tokens per second of jinfer's decode time. */
	public double decodeTokS() {
		return rate(outTok, engineDecodeNanos);
	}

	/** Output tokens after the first per second of the app-observed stream. */
	public double e2eTokS() {
		return rate(outTok - 1, streamNanos);
	}

	public static String csvHeader() {
		return "time,model,temperature,turnOnModel,prompt,context,thinking,queueMs,ttftMs,ttfaMs,streamMs,totalMs,"
				+ "inTok,restoredTok,outTok,reasoningTok,cacheTier,cacheUse,enginePrefillMs,engineDecodeMs,"
				+ "prefillTokS,decodeTokS,e2eTokS,error";
	}

	public String toCsvRow() {
		return Stream.of(time, model, temperature, turnOnModel, prompt, context, thinking,
				f(ms(queueNanos)), f(ttftMs()), f(ttfaMs()), f(ms(streamNanos)), f(totalMs()),
				inTok, restoredTok, outTok, reasoningTok, cacheTier, cacheUse(),
				f(enginePrefillMs()), f(ms(engineDecodeNanos)),
				f(prefillTokS()), f(decodeTokS()), f(e2eTokS()), error == null ? "" : error)
				.map(TurnMetrics::csv)
				.collect(Collectors.joining(","));
	}

	/** One line for the log. */
	public String summary() {
		return String.format(Locale.ROOT,
				"%s %s [%s] ttft %.0f ms, ttfa %.0f ms | prefill %d tok (%d restored, %s %s) in %.0f ms = %.1f tok/s"
						+ " | decode %d tok (%d reasoning) = %.1f tok/s, e2e %.1f tok/s | total %.0f ms%s",
				temperature, prompt, context, ttftMs(), ttfaMs(), inTok, restoredTok, cacheUse(), cacheTier,
				enginePrefillMs(), prefillTokS(), outTok, reasoningTok, decodeTokS(), e2eTokS(), totalMs(),
				error == null ? "" : " [error: " + error + "]");
	}

	static double ms(long nanos) {
		return nanos < 0 ? -1 : nanos / 1e6;
	}

	private static double rate(int tokens, long nanos) {
		return tokens > 0 && nanos > 0 ? tokens / (nanos / 1e9) : 0;
	}

	private static String f(double value) {
		return String.format(Locale.ROOT, "%.1f", value);
	}

	private static String csv(Object value) {
		String s = String.valueOf(value);
		return s.contains(",") || s.contains("\"") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
	}
}
