package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The first commit of the repository has no parent, so that it is credited with all elements that are followed back to it. */
public class FirstCommitBlameTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	/** Commits the versions of the file, and checks the last one. Each of its lines starts with the number of the commit that it is credited to. */
	private void assertBlame(String expected, String... versions) throws Exception {
		for (String version : versions)
			r.commit(PATH, version, "commit");
		r.commit(PATH, expected.replaceAll("(?m)^\\d ", ""), "commit");
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(versions.length), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(1 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	@Test
	public void annotationsOfClasses() throws Exception {
		assertBlame(
			"0 @Deprecated\n" +
			"0 @Named(\"a\")\n" +
			"0 class A {\n" +
			"0 	@Nested\n" +
			"0 	static class Task {\n" +
			"0 		int id;\n" +
			"0 	}\n" +
			"0 	@FunctionalInterface\n" +
			"0 	interface Store {\n" +
			"0 		String name();\n" +
			"0 	}\n" +
			"0 	@Unique\n" +
			"0 	enum Color {\n" +
			"0 		RED\n" +
			"0 	}\n" +
			"0 	@Documented\n" +
			"0 	@interface Marker {\n" +
			"0 		String value();\n" +
			"0 	}\n" +
			"0 }\n");
	}

	@Test
	public void statementsAndCommentsInInitializers() throws Exception {
		assertBlame(
			"0 class A {\n" +
			"0 	static int size;\n" +
			"0 	int id;\n" +
			"0 	static {\n" +
			"0 		// the default size\n" +
			"0 		size = 5;\n" +
			"0 		if (size > 3) {\n" +
			"0 			size = 6;\n" +
			"0 		}\n" +
			"0 	}\n" +
			"0 	{\n" +
			"0 		/* the first id */\n" +
			"0 		id = 7;\n" +
			"0 	}\n" +
			"0 	static class Task {\n" +
			"0 		static int width;\n" +
			"0 		static {\n" +
			"0 			width = 8;\n" +
			"0 		}\n" +
			"0 	}\n" +
			"0 }\n");
	}

	@Test
	public void linesChangedInALaterCommit() throws Exception {
		assertBlame(
			"0 @Deprecated\n" +
			"1 @Named(\"b\")\n" +
			"0 class A {\n" +
			"0 	static int size;\n" +
			"0 	static int width;\n" +
			"0 	static {\n" +
			"0 		size = 5;\n" +
			"1 		width = load(size);\n" +
			"0 	}\n" +
			"0 }\n",
			"@Deprecated\n" +
			"@Named(\"a\")\n" +
			"class A {\n" +
			"	static int size;\n" +
			"	static int width;\n" +
			"	static {\n" +
			"		size = 5;\n" +
			"		width = load();\n" +
			"	}\n" +
			"}\n");
	}
}
