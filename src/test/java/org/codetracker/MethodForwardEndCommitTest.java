package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The end commit of forward method tracking is optional: it is the HEAD of the repository when the tracker is built. */
public class MethodForwardEndCommitTest {
	private static final String FILE = "src/a.c";
	@TempDir
	Path dir;

	private static String function(String body) {
		return "int f(int a)\n{\n\t" + body + "\n}\n";
	}

	private static MethodTracker.Builder f(MethodTrackerSkipTest.TestRepository r, String start) {
		return CodeTracker.methodTracker().repository(r.git.getRepository()).filePath(FILE).startCommitId(start)
				.methodName("f").methodDeclarationLineNumber(1);
	}

	private static List<String> commits(MethodTracker tracker) throws Exception {
		return tracker.track().getHistoryInfoList().stream().map(History.HistoryInfo::getCommitId).collect(Collectors.toList());
	}

	@Test
	public void withoutAnEndCommitTracksToTheHeadWhenBuilt() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, function("return a;"), "introduce f");
			String c2 = r.commit(FILE, function("return a + 1;"), "change f");
			MethodTracker tracker = f(r, c1).buildForward();
			String c3 = r.commit(FILE, function("return a + 2;"), "change f after the tracker is built");
			assertEquals(c2, ((MethodForwardTrackerImpl) tracker).getEndCommitId());
			assertEquals(commits(f(r, c1).endCommitId(c2).buildForward()), commits(tracker));
			assertEquals(commits(f(r, c1).endCommitId(c3).buildForward()), commits(f(r, c1).buildForward()));
		}
	}

	@Test
	public void rejectsAnEndCommitThatDoesNotExist() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, function("return a;"), "introduce f");
			assertThrows(IllegalArgumentException.class, () -> f(r, c1).endCommitId("no-such-branch").buildForward());
		}
	}

	/** The local cache has no HEAD. */
	@Test
	public void theLocalCacheNeedsAnEndCommit() {
		assertThrows(IllegalArgumentException.class, () -> CodeTracker.methodTracker().gitURL("https://github.com/checkstyle/checkstyle.git")
				.filePath("A.java").startCommitId("0123456789012345678901234567890123456789").methodName("f").methodDeclarationLineNumber(1).buildForwardWithLocalFiles());
	}
}
