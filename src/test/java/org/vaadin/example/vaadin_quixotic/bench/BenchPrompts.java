package org.vaadin.example.vaadin_quixotic.bench;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Preset prompts of three lengths; the token counts in the labels are for the prompt text,
 * before the ~130 tokens of system prompt and tool definitions. The long ones repeat numbered
 * paragraphs, so their token counts are stable from run to run, and still fit in the default
 * 4096-token context with room for a 512-token answer.
 */
public enum BenchPrompts {

	SHORT("Short (~15 tok)", "Explain in two sentences what a JIT compiler does."),
	MEDIUM("Medium (~500 tok)", document(9) + "\n\nSummarize the notes above in three sentences."),
	LONG("Long (~2000 tok)", document(35) + "\n\nSummarize the notes above in three sentences.");

	/** Holder class: enum constants initialize before an enum's own static fields. */
	private static final class Text {
		static final String[] PARAGRAPHS = {
			"The harbour office opens at seven and closes at nineteen. Boats arriving after closing "
					+ "time moor at the guest pier and register the next morning. Water and electricity "
					+ "are available at every berth, and the fuel station accepts cards only.",
			"Winter storage begins in October. Owners must remove sails, empty the water tanks and "
					+ "leave the keys at the office. The crane lifts boats up to twelve tonnes, and the "
					+ "schedule is published two weeks in advance on the notice board.",
			"The sauna is heated on Wednesdays and Saturdays. Guests book a one-hour slot at the "
					+ "office, and towels can be rented. Children under twelve must be accompanied by an "
					+ "adult, and the sauna closes for cleaning at twenty-one.",
			"A new floating pier was built last summer. It has thirty berths for boats up to ten "
					+ "metres, each with a finger pontoon. Larger boats use the outer breakwater, where "
					+ "the depth is four metres even at the lowest water level." };
	}

	private final String label;
	private final String text;

	BenchPrompts(String label, String text) {
		this.label = label;
		this.text = text;
	}

	public String label() {
		return label;
	}

	public String text() {
		return text;
	}

	/** The preset whose text this is, if any. */
	public static Optional<BenchPrompts> of(String text) {
		return Arrays.stream(values()).filter(p -> p.text.equals(text)).findFirst();
	}

	private static String document(int paragraphs) {
		return IntStream.range(0, paragraphs)
				.mapToObj(i -> "Note " + (i + 1) + ". " + Text.PARAGRAPHS[i % Text.PARAGRAPHS.length])
				.collect(Collectors.joining("\n\n"));
	}
}
