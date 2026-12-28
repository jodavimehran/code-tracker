package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The file-level blame of nested classes, and of fields that have the same declaration in a class and its nested class. */
public class NestedClassBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final String OTHER_PATH = "src/p/B.java";
	private static final String OTHER =
			"	int count;\n" +
			"	void print() {\n" +
			"		System.out.println(count);\n" +
			"	}\n";
	private static final String CHECKER =
			"	/**\n" +
			"	 * Checks the names.\n" +
			"	 */\n" +
			"	@Deprecated\n" +
			"	static class Checker implements Runnable {\n" +
			"		/** The limit. */\n" +
			"		@Deprecated\n" +
			"		private final int limit;\n" +
			"		private String name;\n" +
			"		Checker(int limit, String name) {\n" +
			"			this.limit = limit;\n" +
			"			this.name = name;\n" +
			"		}\n" +
			"		@Override\n" +
			"		public void run() {\n" +
			"			// too long\n" +
			"			if (name.length() > limit) {\n" +
			"				System.out.println(\"too long: \" + name);\n" +
			"			}\n" +
			"		}\n" +
			"		enum Level {\n" +
			"			LOW,\n" +
			"			HIGH\n" +
			"		}\n" +
			"	}\n";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;
	private final List<String> commits = new ArrayList<>();

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
		//the file of the tests is added in a later commit
		commit(OTHER, null);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	private static String javaClass(String name, String body) {
		return "package p;\nclass " + name + " {\n" + body + "}\n";
	}

	/** Commits the bodies of the other class and, unless it is null, of the class that is blamed. */
	private void commit(String other, String body) throws Exception {
		if (body != null) {
			Path file = dir.resolve(PATH);
			Files.createDirectories(file.getParent());
			Files.write(file, javaClass("A", body).getBytes(StandardCharsets.UTF_8));
			r.git.add().addFilepattern(PATH).call();
		}
		commits.add(r.commit(OTHER_PATH, javaClass("B", other), "commit " + commits.size()));
	}

	/** Each line of the expected class body starts with the number of the commit that it is credited to. */
	private void assertBlame(String expected) throws Exception {
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), commits.get(commits.size() - 1), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(3 + i);
			blame.append(info == null ? "-" : commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** Removes the commit numbers. */
	private static String text(String expected) {
		return expected.replaceAll("(?m)^\\d ", "");
	}

	/** Adds the commit number to each line. */
	private static String at(int commit, String text) {
		return text.replaceAll("(?m)^(?=.)", commit + " ");
	}

	@Test
	public void commentsOfFieldsWithTheSameDeclaration() throws Exception {
		String body =
				"1 	/** The type. */\n" +
				"1 	private String type;\n" +
				"1 	int id;\n" +
				"1 	static class Builder {\n" +
				"1 		/** The type in the builder. */\n" +
				"1 		private String type;\n" +
				"1 		int number;\n" +
				"1 	}\n";
		commit(OTHER, text(body));
		assertBlame(body);
	}

	@Test
	public void commentsOfFieldsWithTheSameDeclarationAddedLater() throws Exception {
		commit(OTHER,
				"	int id;\n" +
				"	static class Builder {\n" +
				"		int number;\n" +
				"	}\n");
		String body =
				"2 	/** The type. */\n" +
				"2 	private String type;\n" +
				"1 	int id;\n" +
				"1 	static class Builder {\n" +
				"2 		/** The type in the builder. */\n" +
				"2 		private String type;\n" +
				"1 		int number;\n" +
				"1 	}\n";
		commit(OTHER, text(body));
		assertBlame(body);
	}

	@Test
	public void annotationsOfFieldsWithTheSameDeclaration() throws Exception {
		String body =
				"1 	@Deprecated\n" +
				"1 	private String type;\n" +
				"1 	int id;\n" +
				"1 	static class Builder {\n" +
				"1 		@Deprecated\n" +
				"1 		private String type;\n" +
				"1 		int number;\n" +
				"1 	}\n";
		commit(OTHER, text(body));
		assertBlame(body);
	}

	@Test
	public void annotationsOfFieldsWithTheSameDeclarationAddedLater() throws Exception {
		commit(OTHER,
				"	int id;\n" +
				"	static class Builder {\n" +
				"		int number;\n" +
				"	}\n");
		String body =
				"2 	@Deprecated\n" +
				"2 	private String type;\n" +
				"1 	int id;\n" +
				"1 	static class Builder {\n" +
				"2 		@Deprecated\n" +
				"2 		private String type;\n" +
				"1 		int number;\n" +
				"1 	}\n";
		commit(OTHER, text(body));
		assertBlame(body);
	}

	@Test
	public void nestedClassMovedIntoNewFile() throws Exception {
		commit(OTHER + CHECKER, null);
		String body = "2 	int total;\n" + at(2, CHECKER);
		commit(OTHER, text(body));
		assertBlame(body);
	}

	@Test
	public void nestedClassMovedIntoExistingFile() throws Exception {
		commit(OTHER + CHECKER, "	int total;\n");
		String body = "1 	int total;\n" + at(2, CHECKER);
		commit(OTHER, text(body));
		assertBlame(body);
	}

	/** The nested class is moved into the file between other changes. The commit that added the file does not have it yet. */
	@Test
	public void nestedClassIsNotCreditedToTheCommitThatAddedTheFile() throws Exception {
		commit(OTHER + CHECKER, "	int total;\n");
		commit(OTHER + CHECKER, "	long total;\n");
		commit(OTHER, "	long total;\n" + CHECKER);
		//a commit that does not change the file
		commit(OTHER.replace("count", "number"), null);
		String body = "5 	double total;\n" + at(3, CHECKER);
		commit(OTHER, text(body));
		assertBlame(body);
	}
}
