package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/** What the local file tracker reads from the oracle cache, on real entries of it. */
public class FileTrackerWithLocalFilesTest {
	private static final String JETTY = "https://github.com/eclipse/jetty.project.git";
	private static final String MERGE = "1ecaac9383f3f6d51147d670248170eb90a2c551";
	private static final String FROM_SIDE_BRANCH = "jetty-servlet/src/test/java/org/eclipse/jetty/servlet/ServletHolderTest.java";
	private static final String CHANGED_BY_MERGE = "jetty-servlet/src/main/java/org/eclipse/jetty/servlet/ServletHolder.java";

	@Test
	public void recognizesAFileThatAMergeTookFromItsSideBranch() throws Exception {
		FileTrackerWithLocalFilesImpl tracker = new FileTrackerWithLocalFilesImpl(JETTY, MERGE, FROM_SIDE_BRANCH);
		assertTrue(tracker.fileUnchangedOnlyInNonFirstParent(MERGE, FROM_SIDE_BRANCH));
		assertFalse(tracker.fileUnchangedOnlyInNonFirstParent(MERGE, CHANGED_BY_MERGE));
		assertFalse(tracker.fileUnchangedOnlyInNonFirstParent(MERGE, "not/changed/by/the/Merge.java"));
	}

	@Test
	public void namesTheCommitThatIsMissingFromTheCache() {
		String uncached = "0123456789012345678901234567890123456789";
		FileTrackerWithLocalFilesImpl tracker = new FileTrackerWithLocalFilesImpl(JETTY, uncached, FROM_SIDE_BRANCH);
		IOException e = assertThrows(IOException.class, () -> tracker.getRequiredLightCommitModel(uncached, FROM_SIDE_BRANCH));
		assertTrue(e.getMessage().contains(uncached), e.getMessage());
	}

	private static List<Integer> linesOf(FileTrackerWithLocalFilesImpl tracker, String commitId) {
		return tracker.getBlameInfo().entrySet().stream().filter(line -> line.getValue() != null && line.getValue().getCommitId().equals(commitId))
				.map(line -> line.getKey()).sorted().collect(Collectors.toList());
	}

	/** The merge took the file from a branch that had it in org.springframework.context/, while the main branch had moved it to spring-context/. The lines are those of git blame. */
	@Test
	public void followsAFileThatAMergeTookFromAnotherSourceFolder() throws Exception {
		FileTrackerWithLocalFilesImpl tracker = new FileTrackerWithLocalFilesImpl("https://github.com/spring-projects/spring-framework.git", "b325c74216fd9564a36602158fa1269e2e832874",
				"spring-context/src/main/java/org/springframework/context/annotation/ConfigurationClassPostProcessor.java");
		tracker.blame();
		assertEquals(List.of(), linesOf(tracker, "3e81482760f742d078e71b166cc0f7c3c2eb6abb"));
		assertEquals(List.of(49, 168, 175, 176, 177, 178, 179, 180, 181, 182, 183, 184, 185, 186, 190, 290, 300, 309, 322, 326), linesOf(tracker, "fc416bcb0bac38805c01f65ec1a8a08a13e3836f"));
	}
}
