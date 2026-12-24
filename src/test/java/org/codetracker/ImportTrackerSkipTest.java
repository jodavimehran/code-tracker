package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.codetracker.api.History;
import org.codetracker.element.Import;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.UMLModel;

/** Import blame parses only the commits whose diff touches the import or its class, until it finds the change to return. */
public class ImportTrackerSkipTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingImportTracker extends ImportTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingImportTracker(Repository repository, String startCommitId, int classLine, int importLine) {
			super(repository, startCommitId, PATH, "p.A", classLine, CodeElementType.IMPORT_DECLARATION, importLine, importLine);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String imports, String nBody) {
		return "package p;\n\n" + imports + "\nclass A {\n    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	@Test
	public void commitsThatDoNotTouchTheImportAreNotParsed() throws Exception {
		String list = "import java.util.List;\n", set = "import java.util.Set;\n";
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(PATH, javaClass(list, "a();"), "introduce A");
			r.commit(PATH, javaClass(list, "b();"), "change n");
			r.commit(PATH, javaClass(list + set, "b();"), "add another import");
			r.commit(PATH, javaClass(list + set, "c();"), "change n");
			String c5 = r.commit(PATH, javaClass(list + set, "d();"), "change n");
			String c6 = r.commit(PATH, javaClass(list + set, "e();"), "change n");
			CountingImportTracker tracker = new CountingImportTracker(r.git.getRepository(), c6, 6, 3);
			History.HistoryInfo<Import> blame = tracker.blame();
			assertEquals(c1, blame.getCommitId());
			//the first step reads the last two commits, and the others are skipped until the first commit
			assertEquals(Map.of(c6, 2, c5, 1, c1, 1), tracker.parsed, "of " + r.commits);
		}
	}

	@Test
	public void commitsBeforeTheOneThatAddsTheImportAreNotParsed() throws Exception {
		String list = "import java.util.List;\n", set = "import java.util.Set;\n";
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(PATH, javaClass(list, "a();"), "introduce A");
			r.commit(PATH, javaClass(list, "b();"), "change n");
			String c3 = r.commit(PATH, javaClass(list, "c();"), "change n");
			String c4 = r.commit(PATH, javaClass(list + set, "c();"), "add the import");
			CountingImportTracker tracker = new CountingImportTracker(r.git.getRepository(), c4, 6, 4);
			assertEquals(c4, tracker.blame().getCommitId());
			assertEquals(Map.of(c4, 2, c3, 1), tracker.parsed, "of " + r.commits);
		}
	}
}
