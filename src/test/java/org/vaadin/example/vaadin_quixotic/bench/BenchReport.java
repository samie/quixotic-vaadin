package org.vaadin.example.vaadin_quixotic.bench;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import org.vaadin.example.vaadin_quixotic.ai.InferenceRuntimeInfo;

/**
 * Writes finished turns to {@code target/bench/chat-speed-<time>.csv}, one file per JVM, with
 * the inference runtime (JVM, CPU, jinfer settings) as {@code #} comment lines at the top so
 * that runs on different machines can be compared. Also formats a summary table.
 */
public final class BenchReport {

	private static Path file;

	private BenchReport() {
	}

	public static synchronized Path append(TurnMetrics metrics) {
		try {
			if (file == null) {
				Path dir = Path.of("target", "bench");
				Files.createDirectories(dir);
				file = dir.resolve("chat-speed-"
						+ LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".csv");
				String header = InferenceRuntimeInfo.describe().lines()
						.map(line -> "# " + line.strip())
						.collect(Collectors.joining("\n")) + "\n" + TurnMetrics.csvHeader() + "\n";
				Files.writeString(file, header);
			}
			Files.writeString(file, metrics.toCsvRow() + "\n", StandardOpenOption.APPEND);
			return file;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public static synchronized Path file() {
		return file;
	}

	/**
	 * Medians per temperature, prompt and prompt-cache use ({@link TurnMetrics#cacheUse()}),
	 * which comes from jinfer's own count of restored tokens, so cache hits and misses are
	 * grouped by what really happened rather than by the context mode that was asked for.
	 */
	public static String summaryTable(List<TurnMetrics> turns) {
		Map<String, List<TurnMetrics>> groups = turns.stream()
				.filter(t -> t.error() == null)
				.sorted(Comparator.comparing(TurnMetrics::temperature))
				.collect(Collectors.groupingBy(
						t -> String.format(Locale.ROOT, "%-10s %-18s %-8s", t.temperature(), t.prompt(), t.cacheUse()),
						LinkedHashMap::new, Collectors.toList()));
		StringBuilder sb = new StringBuilder(String.format(Locale.ROOT,
				"%-10s %-18s %-8s %3s %8s %8s %7s %10s %10s %9s %9s%n",
				"temp", "prompt", "cache", "n", "in tok", "restored", "out tok", "ttft ms", "prefill/s",
				"decode/s", "e2e/s"));
		groups.forEach((key, list) -> sb.append(String.format(Locale.ROOT,
				"%s %3d %8.0f %8.0f %7.0f %10.0f %10.1f %9.1f %9.1f%n", key, list.size(),
				median(list, t -> t.inTok()), median(list, t -> t.restoredTok()), median(list, t -> t.outTok()),
				median(list, TurnMetrics::ttftMs), median(list, TurnMetrics::prefillTokS),
				median(list, TurnMetrics::decodeTokS), median(list, TurnMetrics::e2eTokS))));
		return sb.toString();
	}

	static double median(List<TurnMetrics> list, ToDoubleFunction<TurnMetrics> value) {
		double[] values = list.stream().mapToDouble(value).sorted().toArray();
		if (values.length == 0) {
			return 0;
		}
		int mid = values.length / 2;
		return values.length % 2 == 1 ? values[mid] : (values[mid - 1] + values[mid]) / 2;
	}
}
