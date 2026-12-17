package org.vaadin.example.vaadin_quixotic;

import org.springframework.boot.SpringApplication;

/**
 * Starts the app from test sources, so that the test-only {@code /bench} view
 * ({@code bench.ChatBenchView}) is available for manual speed testing:
 *
 * <pre>
 * ./mvnw spring-boot:test-run
 * ./mvnw spring-boot:test-run -Dspring-boot.run.arguments="--bench.model=LiquidAI/LFM2.5-350M-GGUF:Q8_0 --bench.thinking=false"
 * </pre>
 *
 * For a JVM-cold measurement, open {@code /bench} first, click "Load cold" and send one prompt
 * before using any other view; restart to measure it again.
 */
public class BenchApplication {

	public static void main(String[] args) {
		SpringApplication.from(VaadinQuixoticApplication::main).run(args);
	}
}
