package org.codetracker.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

public class BackgroundTest {
	@Test
	@Timeout(value = 30, unit = TimeUnit.SECONDS)
	public void runsWhileTheCallerGoesOn() throws Exception {
		CountDownLatch callerWentOn = new CountDownLatch(1);
		Background<String> result = Background.start(() -> callerWentOn.await(10, TimeUnit.SECONDS) ? "done" : "blocked the caller");
		callerWentOn.countDown();
		assertEquals("done", result.get());
	}

	@Test
	public void aFailureIsThrownAsItIs() {
		IOException exception = new IOException("unreadable");
		assertSame(exception, assertThrows(IOException.class, Background.start(() -> { throw exception; })::get));
		StackOverflowError error = new StackOverflowError();
		assertSame(error, assertThrows(StackOverflowError.class, Background.start(() -> { throw error; })::get));
	}
}
