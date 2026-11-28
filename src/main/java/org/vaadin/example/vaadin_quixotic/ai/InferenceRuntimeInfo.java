package org.vaadin.example.vaadin_quixotic.ai;

import java.lang.management.ManagementFactory;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.qxotic.jam.JAM;
import com.qxotic.jinfer.RuntimeFlags;
import com.qxotic.jinfer.Segments;

/**
 * Describes the runtime settings that decide local inference speed: the JVM, whether a
 * debugger or interpreter-only mode is active, the CPU and memory the JVM sees, jinfer's
 * thread and Vector API settings, and which Jam matrix-product providers are available
 * (the highest-priority available one is used). Each probe is guarded, so a failing one
 * reports its error instead of hiding the rest.
 */
public final class InferenceRuntimeInfo {

	private InferenceRuntimeInfo() {
	}

	public static String describe() {
		Runtime rt = Runtime.getRuntime();
		return String.join("\n  ",
				"Inference runtime:",
				"jvm=" + probe(() -> System.getProperty("java.vm.vendor") + " "
						+ System.getProperty("java.vm.name") + " " + System.getProperty("java.runtime.version")
						+ " (" + System.getProperty("java.vm.info") + ")"),
				"os=" + System.getProperty("os.name") + " " + System.getProperty("os.version")
						+ " " + System.getProperty("os.arch"),
				"debuggerAttached=" + probe(InferenceRuntimeInfo::debuggerAttached),
				"jvmArgs=" + probe(() -> ManagementFactory.getRuntimeMXBean().getInputArguments()),
				"availableProcessors=" + rt.availableProcessors(),
				"physicalMemory=" + probe(InferenceRuntimeInfo::physicalMemory)
						+ ", maxHeap=" + (rt.maxMemory() >> 20) + " MiB",
				"jinfer.threads=" + probe(() -> RuntimeFlags.THREADS)
						+ ", decodeBlockSize=" + probe(() -> RuntimeFlags.DECODE_BLOCK_SIZE)
						+ ", batchCapacity=" + probe(() -> RuntimeFlags.BATCH_CAPACITY),
				"vectorApi=" + probe(() -> Segments.USE_VECTOR_API)
						+ ", vectorBits=" + probe(Segments::vectorBits)
						+ ", fastVectorJit=" + probe(() -> Segments.FAST_VECTOR_JIT)
						+ ", vectorJitDetected=" + probe(Segments::vectorJitDetected),
				"jamProviders=" + probe(InferenceRuntimeInfo::jamProviders));
	}

	/**
	 * Returns a warning when the JVM is running without the C2 compiler (for example with
	 * {@code -XX:TieredStopAtLevel=1}, as Spring Boot's "optimized launch" and IDE run
	 * configurations add, or with {@code -Xint}); otherwise {@code null}. The Vector API
	 * compiles to SIMD instructions only under C2, so without it inference is many times slower.
	 */
	public static String c2Warning() {
		try {
			List<String> args = ManagementFactory.getRuntimeMXBean().getInputArguments();
			for (String arg : args) {
				if (arg.equals("-Xint") || (arg.startsWith("-XX:TieredStopAtLevel=")
						&& !arg.endsWith("=4"))) {
					return "JVM argument " + arg + " disables the C2 compiler, so jinfer's Vector API "
							+ "kernels are not compiled to SIMD code and inference runs many times slower. "
							+ "Remove it (Spring Boot: <optimizedLaunch>false</optimizedLaunch>; "
							+ "IntelliJ: untick \"Enable launch optimization\").";
				}
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	private static boolean debuggerAttached() {
		return ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
				.anyMatch(arg -> arg.startsWith("-agentlib:jdwp") || arg.startsWith("-Xrunjdwp"));
	}

	private static String physicalMemory() {
		if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
			return (os.getTotalMemorySize() >> 20) + " MiB (free " + (os.getFreeMemorySize() >> 20) + " MiB)";
		}
		return "unknown";
	}

	private static String jamProviders() {
		List<JAM.Provider> providers = JAM.providers().stream()
				.sorted(Comparator.comparingInt(JAM.Provider::priority).reversed())
				.toList();
		if (providers.isEmpty()) {
			return "NONE (scalar fallback)";
		}
		return providers.stream()
				.map(p -> p.id() + "(priority=" + p.priority() + ", available=" + probe(p::isAvailable) + ")")
				.collect(Collectors.joining(", "));
	}

	private static String probe(Supplier<?> supplier) {
		try {
			return String.valueOf(supplier.get());
		} catch (Throwable t) {
			return "error: " + t;
		}
	}
}
