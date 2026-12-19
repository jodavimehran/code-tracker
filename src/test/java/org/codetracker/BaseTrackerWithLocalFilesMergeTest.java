package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLOperation;

/** The merge check of local tracking, read from the per-parent cache entries (repo-merge-parent-N.json) in oracle/commits. */
public class BaseTrackerWithLocalFilesMergeTest {
	private static final String OKHTTP = "https://github.com/square/okhttp.git";
	private static final String CALL = "okhttp/src/main/java/com/squareup/okhttp/Call.java";
	private static final String MERGE = "ff622aff0facbd9a77d630610b3e98c1842d223a";
	private static final String SECOND_PARENT = "9abf80c98ec19a4d195ba49e3f450b095f1ccff7";
	private static final String SIDE_COMMIT = "b72c9567df964696afdf4335b9456c28d017afde";

	private static MethodTrackerWithLocalFilesImpl tracker() {
		return new MethodTrackerWithLocalFilesImpl(OKHTTP, MERGE, CALL, "execute", 0);
	}

	@Test
	public void readsTheFileOfTheSecondParent() throws Exception {
		List<String> versions = new ArrayList<>();
		boolean exists = tracker().existsInNonFirstParent(MERGE, CALL, (model, version) -> {
			versions.add(version.getId());
			for (UMLClass umlClass : model.getClassList())
				for (UMLOperation operation : umlClass.getOperations())
					if (operation.getName().equals("execute"))
						return true;
			return false;
		});
		assertTrue(exists);
		assertEquals(List.of(SECOND_PARENT), versions);
	}

	@Test
	public void falseWhenNoNonFirstParentHasIt() throws Exception {
		assertFalse(tracker().existsInNonFirstParent(MERGE, CALL, (model, version) -> false));
	}

	@Test
	public void falseForACommitWithoutParentEntries() throws Exception {
		assertFalse(tracker().existsInNonFirstParent(SIDE_COMMIT, CALL, (model, version) -> true));
	}
}
