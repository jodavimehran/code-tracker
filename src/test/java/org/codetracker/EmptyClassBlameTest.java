package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The comments and annotations of a class without members are followed when the class is moved or renamed. */
public class EmptyClassBlameTest {
	private static final String MARKER =
			"/** Marks the tasks. */\n" +
			"@Deprecated\n" +
			"public interface Marker {\n" +
			"}\n";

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

	/** Each line of the file in the last commit starts with the number of the commit that it is credited to. */
	private void assertBlame(String path, String expected) throws Exception {
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(r.commits.size() - 1), path);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(1 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** Commits the file, moves it with the new content, and checks the new content. */
	private void assertBlameOfMovedFile(String path, String content, String newPath, String expected) throws Exception {
		r.commit(path, content, "commit 1");
		r.rename(path, newPath, expected.replaceAll("(?m)^\\d ", ""), "commit 2");
		assertBlame(newPath, expected);
	}

	@Test
	public void nestedClassInAMovedFile() throws Exception {
		assertBlameOfMovedFile("src/p/A.java",
				"package p;\n" +
				"public class A {\n" +
				"	int count;\n" +
				"	void run() {\n" +
				"		count++;\n" +
				"	}\n" +
				"	/** Marks the tasks. */\n" +
				"	@Deprecated\n" +
				"	static class Marker {\n" +
				"	}\n" +
				"}\n",
				"src/q/A.java",
				"2 package q;\n" +
				"1 public class A {\n" +
				"1 	int count;\n" +
				"1 	void run() {\n" +
				"1 		count++;\n" +
				"1 	}\n" +
				"1 	/** Marks the tasks. */\n" +
				"1 	@Deprecated\n" +
				"1 	static class Marker {\n" +
				"1 	}\n" +
				"1 }\n");
	}

	@Test
	public void movedClass() throws Exception {
		assertBlameOfMovedFile("src/p/Marker.java", "/* License */\npackage p;\n" + MARKER, "src/q/Marker.java",
				"1 /* License */\n" +
				"2 package q;\n" +
				MARKER.replaceAll("(?m)^", "1 ").replaceAll("1 $", ""));
	}

	@Test
	public void renamedClass() throws Exception {
		assertBlameOfMovedFile("src/p/Marker.java", "/* License */\npackage p;\n" + MARKER, "src/p/Tag.java",
				"1 /* License */\n" +
				"1 package p;\n" +
				"1 /** Marks the tasks. */\n" +
				"1 @Deprecated\n" +
				"2 public interface Tag {\n" +
				"1 }\n");
	}
}
