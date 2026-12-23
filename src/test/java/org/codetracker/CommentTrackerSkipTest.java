package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.codetracker.api.History;
import org.codetracker.element.Comment;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.UMLModel;

/** Comment blame parses only the commits whose diff touches the comment or its container, with the same result. */
public class CommentTrackerSkipTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingCommentTracker extends CommentTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingCommentTracker(Repository repository, String startCommitId, String name, int line, CodeElementType type, int commentLine) {
			super(repository, startCommitId, PATH, name, line, type, commentLine, commentLine);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String header, String classJavadoc, String attributeComment, String methodComment, String nBody) {
		return header + "\n"                      // 1
				+ "package p;\n\n"                // 2
				+ classJavadoc + "\n"             // 4
				+ "public class A {\n"            // 5
				+ "    " + attributeComment + "\n" // 6
				+ "    int limit = 1;\n\n"        // 7
				+ "    void m() {\n"              // 9
				+ "        " + methodComment + "\n" // 10
				+ "        a();\n    }\n\n"
				+ "    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** Blames a comment that the third of six commits changes; the others change only n(). */
	private void assertBlame(String name, int line, CodeElementType type, int commentLine, String... changed) throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(PATH, javaClass("/* old header */", "/** Old javadoc. */", "// old limit", "// old call", "p();"), "introduce A");
			String c2 = r.commit(PATH, javaClass("/* old header */", "/** Old javadoc. */", "// old limit", "// old call", "q();"), "change n");
			String c3 = r.commit(PATH, javaClass(changed[0], changed[1], changed[2], changed[3], "q();"), "change the comment");
			String c4 = r.commit(PATH, javaClass(changed[0], changed[1], changed[2], changed[3], "r();"), "change n");
			String c5 = r.commit(PATH, javaClass(changed[0], changed[1], changed[2], changed[3], "s();"), "change n");
			String c6 = r.commit(PATH, javaClass(changed[0], changed[1], changed[2], changed[3], "t();"), "change n");
			CountingCommentTracker tracker = new CountingCommentTracker(r.git.getRepository(), c6, name, line, type, commentLine);
			History.HistoryInfo<Comment> blame = tracker.blame();

			assertEquals(c3, blame.getCommitId());
			//c6 is read as the start and by the first step, with its parent c5; c5 and c4 are skipped
			assertEquals(Map.of(c6, 2, c5, 1, c3, 1, c2, 1), tracker.parsed, "of " + c2 + " " + c3 + " " + c4 + " " + c5 + " " + c6);
		}
	}

	@Test
	public void commentOfAMethod() throws Exception {
		assertBlame("m", 9, CodeElementType.LINE_COMMENT, 10, "/* old header */", "/** Old javadoc. */", "// old limit", "// new call");
	}

	@Test
	public void commentOfAnAttribute() throws Exception {
		assertBlame("limit", 7, CodeElementType.LINE_COMMENT, 6, "/* old header */", "/** Old javadoc. */", "// new limit", "// old call");
	}

	@Test
	public void javadocOfAClass() throws Exception {
		assertBlame("p.A", 5, CodeElementType.JAVADOC, 4, "/* old header */", "/** New javadoc. */", "// old limit", "// old call");
	}

	@Test
	public void headerOfAFile() throws Exception {
		assertBlame("p.A", 5, CodeElementType.BLOCK_COMMENT, 1, "/* new header */", "/** Old javadoc. */", "// old limit", "// old call");
	}

	/** The tracker does not queue the comment again after a NO CHANGE, as it is not a comment of the attribute itself. */
	@Test
	public void commentInAnAnonymousClassOfAnAttribute() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			for (int i = 1; i <= 6; i++)
				r.commit(PATH, "package p;\n\npublic class A {\n    Runnable run = new Runnable() {\n        public void run() {\n            // inside\n            a();\n        }\n    };\n\n"
						+ "    void k() {\n        n(" + i + ");\n    }\n}\n", "commit " + i);
			CountingCommentTracker tracker = new CountingCommentTracker(r.git.getRepository(), r.commits.get(5), "run", 4, CodeElementType.LINE_COMMENT, 6);
			assertEquals(r.commits.get(0), tracker.blame().getCommitId());
			assertEquals(Map.of(r.commits.get(5), 2, r.commits.get(4), 1, r.commits.get(0), 1), tracker.parsed, "of " + r.commits);
		}
	}
}
