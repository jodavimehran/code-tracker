package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.Import;
import org.eclipse.jgit.api.MergeResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** Import blame returns the commit that introduced the import, also when its class changes, moves, or is merged after it. */
public class ImportTrackerBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final String LIST = "import java.util.List;\n", SET = "import java.util.Set;\n";

	@TempDir
	Path dir;

	private static String javaClass(String imports, String modifier, String nBody) {
		return "package p;\n\n" + imports + "\n" + modifier + "class A {\n    void n() {\n        " + nBody + "\n    }\n\n    static class Nested {\n        int f;\n    }\n}\n";
	}

	/** Blames the second import, which is in line 4, with the class in line 6. */
	private static String blame(MethodTrackerSkipTest.TestRepository r, String startCommitId, String path) throws Exception {
		History.HistoryInfo<Import> blame = new ImportTrackerImpl(r.git.getRepository(), startCommitId, path, "p.A", 6, CodeElementType.IMPORT_DECLARATION, 4, 4).blame();
		assertNotNull(blame, "no blame, commits " + r.commits);
		return blame.getCommitId();
	}

	@Test
	public void importAddedBeforeAChangeOfItsClass() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(PATH, javaClass(LIST, "", "a();"), "introduce A");
			String added = r.commit(PATH, javaClass(LIST + SET, "", "a();"), "add the import");
			r.commit(PATH, javaClass(LIST + SET, "", "b();"), "change n");
			r.commit(PATH, javaClass(LIST + SET, "public ", "b();"), "make A public");
			String last = r.commit(PATH, javaClass(LIST + SET, "public ", "c();"), "change n");
			assertEquals(added, blame(r, last, PATH));
		}
	}

	@Test
	public void importAddedBeforeItsFileMovesToAnotherSourceFolder() throws Exception {
		String newPath = "src/main/java/p/A.java";
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(PATH, javaClass(LIST, "", "a();"), "introduce A");
			String added = r.commit(PATH, javaClass(LIST + SET, "", "a();"), "add the import");
			String moved = r.rename(PATH, newPath, javaClass(LIST + SET, "", "a();"), "move the source folder");
			assertEquals(added, blame(r, moved, newPath));
		}
	}

	@Test
	public void importAddedInTheSideBranchOfAMerge() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(PATH, javaClass(LIST, "", "a();"), "introduce A");
			String main = r.git.getRepository().getBranch();
			r.git.checkout().setCreateBranch(true).setName("side").call();
			String added = r.commit(PATH, javaClass(LIST + SET, "", "a();"), "add the import");
			r.git.checkout().setName(main).call();
			r.commit(PATH, javaClass(LIST, "", "b();"), "change n");
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			assertEquals(added, blame(r, merge.getNewHead().getName(), PATH));
		}
	}
}
