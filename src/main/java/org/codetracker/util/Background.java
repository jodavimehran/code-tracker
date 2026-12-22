package org.codetracker.util;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** A call that runs on another thread while the caller goes on, such as parsing one side of a comparison while the caller parses the other. */
public class Background<T> {
	//daemon threads, so that they do not keep the JVM running
	private static final ExecutorService THREADS = Executors.newCachedThreadPool(task -> {
		Thread thread = new Thread(task, "codetracker-background");
		thread.setDaemon(true);
		return thread;
	});
	private final Future<T> result;

	private Background(Future<T> result) {
		this.result = result;
	}

	public static <T> Background<T> start(Callable<T> call) {
		return new Background<>(THREADS.submit(call));
	}

	/** Waits for the call's result; throws what the call threw. */
	public T get() throws Exception {
		try {
			return result.get();
		} catch (ExecutionException e) {
			if (e.getCause() instanceof Error)
				throw (Error) e.getCause();
			throw (Exception) e.getCause();
		}
	}
}
