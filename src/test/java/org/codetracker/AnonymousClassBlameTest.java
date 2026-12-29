package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.stream.Collectors;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.element.Attribute;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The fields and methods of anonymous classes. Many anonymous classes of a file can have the same field, or the same name. */
public class AnonymousClassBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final String MOVED_PATH = "src/q/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
		//the file of the tests is added in a later commit
		r.commit("src/p/Other.java", "package p;\nclass Other {\n}\n", "commit 0");
	}

	@AfterEach
	public void close() {
		r.close();
	}

	private static String file(String packageName, String body) {
		return "package " + packageName + ";\nclass A {\n" + body + "}\n";
	}

	private void commit(String body) throws Exception {
		r.commit(PATH, file("p", body), "commit " + r.commits.size());
	}

	private static String text(String expected) {
		return expected.replaceAll("(?m)^[\\d?] ", "");
	}

	/** Each line of the class body in the last commit starts with the number of the commit that it is credited to, or with ? if it is not checked. */
	private void assertBlame(String path, String expected) throws Exception {
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(r.commits.size() - 1), path);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(3 + i);
			blame.append(lines[i].startsWith("?") ? "?" : info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** The changes that the attribute tracker reports for the field "count" in a line of the class body, each with the number of its commit. */
	private String history(String path, int line) throws Exception {
		History<Attribute> history = CodeTracker.attributeTracker().repository(r.git.getRepository()).filePath(path)
				.startCommitId(r.commits.get(r.commits.size() - 1)).attributeName("count").attributeDeclarationLineNumber(2 + line).build().track();
		return history.getHistoryInfoList().stream()
				.map(info -> r.commits.indexOf(info.getCommitId()) + " " + info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.joining("+")))
				.collect(Collectors.joining(", "));
	}

	private static final String FIRST =
			"1 	Runnable first() {\n" +
			"1 		return new Runnable() {\n" +
			"1 			private int count = 0;\n" +
			"1 			public void run() {\n" +
			"1 				count++;\n" +
			"1 			}\n" +
			"1 		};\n" +
			"1 	}\n";
	private static final String SECOND = FIRST.replace("1 ", "2 ").replace("first", "second").replace("count++", "count--");

	@Test
	public void sameFieldInAMovedFile() throws Exception {
		commit(text(FIRST));
		commit(text(FIRST + SECOND));
		r.rename(PATH, MOVED_PATH, file("q", text(FIRST + SECOND)), "commit 3");
		assertBlame(MOVED_PATH, FIRST + SECOND);
		assertEquals("1 introduced, 3 container change", history(MOVED_PATH, 3));
		assertEquals("2 introduced, 3 container change", history(MOVED_PATH, 11));
	}

	@Test
	public void fieldInANewMethod() throws Exception {
		commit(text(FIRST));
		commit(text(FIRST + SECOND));
		assertBlame(PATH, FIRST + SECOND);
		assertEquals("2 introduced", history(PATH, 11));
	}

	@Test
	public void fieldInANewFile() throws Exception {
		commit(text(FIRST));
		assertBlame(PATH, FIRST);
		assertEquals("1 introduced", history(PATH, 3));
	}

	/** With the new field, the anonymous class has the same fields and methods as another one of the file. */
	@Test
	public void newFieldInAnExistingAnonymousClass() throws Exception {
		String expected = FIRST +
				"1 	Runnable second() {\n" +
				"? 		return new Runnable() {\n" +
				"2 			private int count = 0;\n" +
				"1 			public void run() {\n" +
				"1 				start();\n" +
				"1 			}\n" +
				"1 		};\n" +
				"1 	}\n";
		commit(text(expected.replaceAll("(?m)^2 .*\n", "")));
		commit(text(expected));
		assertBlame(PATH, expected);
		assertEquals("2 introduced", history(PATH, 11));
	}

	/** Both anonymous classes have the same name, because they are arguments of the same method. */
	@Test
	public void methodsOfAnonymousClassesWithTheSameName() throws Exception {
		String expected =
				"1 	void start(java.util.List<Runnable> tasks) {\n" +
				"? 		tasks.add(new Runnable() {\n" +
				"2 			@Override\n" +
				"1 			public void run() {\n" +
				"1 				open();\n" +
				"1 			}\n" +
				"1 		});\n" +
				"? 		tasks.add(new Runnable() {\n" +
				"2 			@Override\n" +
				"1 			public void run() {\n" +
				"1 				save();\n" +
				"1 				close();\n" +
				"1 			}\n" +
				"1 		});\n" +
				"1 	}\n";
		commit(text(expected.replaceAll("(?m)^2 .*\n", "")));
		commit(text(expected));
		assertBlame(PATH, expected);
	}
}
