package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The blame of a file follows its main class, whichever elements its lines belong to. */
public class StartClassBlameTest {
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

	private FileTrackerImpl blame(String path) throws Exception {
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(r.commits.size() - 1), path);
		tracker.blame();
		return tracker;
	}

	/** Checks the file in the last commit. Each of its lines starts with the number of the commit that it is credited to. */
	private void assertBlame(String expected, String path) throws Exception {
		FileTrackerImpl tracker = blame(path);
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(1 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** The lines of the given commit and of the earlier ones, without their numbers. */
	private static String version(String expected, int commit) {
		return expected.replaceAll("(?m)^[" + (commit + 1) + "-9] .*\n", "").replaceAll("(?m)^\\d ", "");
	}

	/** Commits the lines of each commit together with those of the earlier ones, and checks the blame of the last version. */
	private void assertBlameOfAddedLines(String expected, int commits) throws Exception {
		assertBlameOfAddedLines(expected, commits, PATH);
	}

	private void assertBlameOfAddedLines(String expected, int commits, String path) throws Exception {
		for (int i = 0; i < commits; i++) {
			r.commit(path, version(expected, i), "version " + i);
		}
		assertBlame(expected, path);
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"class A {}",
		"@Deprecated class A {}",
		"/** Doc. */ class A {}",
		"class A {} // c",
		"interface A { void m(); }",
		"class A { int x; }",
		"enum A { X }",
		"class B {} class A {}"
	})
	public void classOnOneLine(String declaration) throws Exception {
		assertBlameOfAddedLines(
			"0 package p;\n" +
			"1 import java.util.List;\n" +
			"0 " + declaration + "\n", 2);
	}

	@Test
	public void nestedClassAddedToClassWithAnnotationOnItsLine() throws Exception {
		assertBlameOfAddedLines(
			"0 package p;\n" +
			"0 import java.util.List;\n" +
			"0 @Deprecated class A {\n" +
			"1 	class N {\n" +
			"1 		int y;\n" +
			"1 	}\n" +
			"0 	int x;\n" +
			"0 	void m() {\n" +
			"0 		x = 1;\n" +
			"0 	}\n" +
			"0 }\n", 2);
	}

	@Test
	public void classAddedAboveMainClass() throws Exception {
		assertBlameOfAddedLines(
			"0 package p;\n" +
			"0 import java.util.List;\n" +
			"1 class B {\n" +
			"1 	int y;\n" +
			"1 }\n" +
			"0 class A {\n" +
			"0 	int x;\n" +
			"0 }\n", 2);
	}

	@Test
	public void classAddedBelowMainClass() throws Exception {
		assertBlameOfAddedLines(
			"0 package p;\n" +
			"0 import java.util.List;\n" +
			"0 class A {\n" +
			"0 	int x;\n" +
			"0 }\n" +
			"1 class B {\n" +
			"1 	int y;\n" +
			"1 }\n", 2);
	}

	/** The name of the file is not that of a class, so that the first class is followed. */
	@Test
	public void noClassWithNameOfFile() throws Exception {
		assertBlameOfAddedLines(
			"0 package p;\n" +
			"0 @Deprecated class B {}\n" +
			"0 class C {\n" +
			"1 	int x;\n" +
			"0 }\n", 2);
	}

	private static final String PACKAGE_INFO =
		"0 /*\n" +
		"0  * The license.\n" +
		"0  */\n" +
		"0 /**\n" +
		"0  * The documentation.\n" +
		"1  * More documentation.\n" +
		"0  */\n" +
		"2 @Deprecated\n" +
		"0 package p;\n" +
		"2 import java.util.List;\n" +
		"1 // the end\n";

	@Test
	public void packageInfo() throws Exception {
		assertBlameOfAddedLines(PACKAGE_INFO, 3, "src/p/package-info.java");
	}

	@Test
	public void packageInfoWithoutComment() throws Exception {
		assertBlameOfAddedLines("1 @Deprecated\n0 package p;\n", 2, "src/p/package-info.java");
	}

	@Test
	public void packageInfoWithAnnotationOnLineOfPackage() throws Exception {
		assertBlameOfAddedLines("1 // the package\n0 @Deprecated package p;\n", 2, "src/p/package-info.java");
	}

	@Test
	public void packageInfoMovedToAnotherSourceFolder() throws Exception {
		String oldPath = "src/p/package-info.java", path = "src/main/java/p/package-info.java";
		r.commit(oldPath, version(PACKAGE_INFO, 0), "introduce the file");
		r.rename(oldPath, path, version(PACKAGE_INFO, 1), "move the file and change it");
		r.commit(path, version(PACKAGE_INFO, 2), "change the file");
		assertBlame(PACKAGE_INFO, path);
	}

	/** The class and the file of its package have separate histories. */
	@Test
	public void packageInfoNextToClass() throws Exception {
		r.commit(PATH, "package p;\nclass A {\n}\n", "introduce the class");
		r.commit("src/p/package-info.java", "/** The documentation. */\npackage p;\n", "introduce the file");
		r.commit(PATH, "package p;\nclass A {\n\tint x;\n}\n", "change the class");
		assertBlame("1 /** The documentation. */\n1 package p;\n", "src/p/package-info.java");
		assertBlame("0 package p;\n0 class A {\n2 	int x;\n0 }\n", PATH);
	}

	@ParameterizedTest
	@ValueSource(strings = {"src/module-info.java", PATH})
	public void fileWithoutType(String path) throws Exception {
		r.commit(path, path.equals(PATH) ? "package p;\n// class A {}\n" : "module m {\n\trequires a;\n}\n", "introduce the file");
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> blame(path));
		assertTrue(e.getMessage().contains(path), e.getMessage());
		assertTrue(e.getMessage().contains(r.commits.get(0)), e.getMessage());
	}
}
