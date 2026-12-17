package org.vaadin.example.vaadin_quixotic.bench;

/** How warm the JVM, the model and its prompt cache were when a turn started. */
public enum Temperature {

	/** First inference in this JVM: C2 has not compiled the kernels, the model is new, no warm-up. */
	JVM_COLD,

	/** First turn on a model loaded without warm-up, in a JVM that has already run inference. */
	MODEL_COLD,

	/** First turn on a model loaded with the warm-up turn, as the app ships. */
	WARMED,

	/** A later turn on the same model. */
	WARM
}
