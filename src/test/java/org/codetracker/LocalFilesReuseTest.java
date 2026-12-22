package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

import gr.uom.java.xmi.UMLModel;

/** What the local trackers read once from the oracle cache, on real entries of it. */
public class LocalFilesReuseTest {
	private static final String CHECKSTYLE = "https://github.com/checkstyle/checkstyle.git";
	private static final String TREE_WALKER = "src/checkstyle/com/puppycrawl/tools/checkstyle/TreeWalker.java";

	@Test
	public void backwardReadsTheLightModelOfACommitOnce() throws Exception {
		String commit = "06f9b6d2558f73962f2e7d984001db0086819c1d";
		MethodTrackerWithLocalFilesImpl backward = new MethodTrackerWithLocalFilesImpl(CHECKSTYLE, commit, TREE_WALKER, "any", 1);
		AbstractTracker.CommitModel model = backward.getLightCommitModel(commit, TREE_WALKER);
		//the check that skips commits, then the step that parses the commit
		assertSame(model, backward.getLightCommitModel(commit, TREE_WALKER));
		assertNotSame(model, backward.getLightCommitModel(commit, "src/Other.java"));
	}

	@Test
	public void forwardParsesAFileVersionOnce() throws Exception {
		String commit = "06f9b6d2558f73962f2e7d984001db0086819c1d", parent = "16ba5b35f9f346e7cea294afaad7f9211605ecaa";
		MethodForwardTrackerWithLocalFilesImpl.CachingBackward backward = new MethodForwardTrackerWithLocalFilesImpl.CachingBackward(CHECKSTYLE, parent, TREE_WALKER, "any", 1);
		UMLModel model = model(backward, parent, false);
		assertSame(model, model(backward, parent, false));
		assertSame(model, model(backward, commit, true));
		assertNotSame(model, model(backward, commit, false));
	}

	/** The cache has the directories of a commit's changed files, so that two entries may give the same version other directories. */
	@Test
	public void forwardDoesNotShareAModelWithOtherDirectories() throws Exception {
		String commit = "00fb7f0c1852eb015933c7c121284597de29caad", parent = "a1706551793b62548d9dcc93731b656f07b125a4";
		MethodForwardTrackerWithLocalFilesImpl.CachingBackward backward = new MethodForwardTrackerWithLocalFilesImpl.CachingBackward(CHECKSTYLE, parent, TREE_WALKER, "any", 1);
		AbstractTracker.CommitModel inParent = backward.getLightCommitModel(parent, TREE_WALKER), inCommit = backward.getLightCommitModel(commit, TREE_WALKER);
		assertEquals(inParent.fileContentsCurrentOriginal, inCommit.fileContentsBeforeOriginal);
		assertNotEquals(inParent.repositoryDirectoriesCurrent, inCommit.repositoryDirectoriesBefore);

		UMLModel model = model(backward, commit, true);
		assertNotSame(model(backward, parent, false), model);
		assertSame(model, model(backward, commit, true));
	}

	private static UMLModel model(MethodForwardTrackerWithLocalFilesImpl.CachingBackward backward, String commitId, boolean parent) throws Exception {
		return backward.lightModel(backward.getLightCommitModel(commitId, TREE_WALKER), commitId, TREE_WALKER, parent);
	}
}
