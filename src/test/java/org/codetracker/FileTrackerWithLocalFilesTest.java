package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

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
}
