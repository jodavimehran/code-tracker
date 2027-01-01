package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Only the blank lines have no blame result. */
public class MissingBlameResultTest {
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

	/** The file without the numbers of the commits at the start of the lines. */
	private static String content(String blame) {
		return blame.replaceAll("(?m)^\\d ", "");
	}

	/** Checks the file in the last commit. Each of its lines starts with the number of the commit that it is credited to. */
	private void assertBlame(String expected, String path) throws Exception {
		Repository repository = r.git.getRepository();
		FileTrackerImpl tracker = new FileTrackerImpl(repository, r.commits.get(r.commits.size() - 1), path);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(1 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** Moves the nested type of Outer to its own file, where it has another name. */
	private void assertNestedTypeMovedToTopLevel(String expected) throws Exception {
		String declaration = content(expected).substring("package p;\n".length());
		r.commit("src/p/Outer.java", "package p;\nclass Outer {\n\tint x;\n\tstatic " + declaration.replace("StandardSize", "Standard") + "}\n", "introduce the nested type");
		Files.writeString(dir.resolve("src/p/Outer.java"), "package p;\nclass Outer {\n\tint x;\n}\n");
		r.git.add().addFilepattern("src/p/Outer.java").call();
		r.commit("src/p/StandardSize.java", content(expected), "move the nested type to its own file");
		assertBlame(expected, "src/p/StandardSize.java");
	}

	@Test
	public void fieldsOfNestedClassMovedToTopLevel() throws Exception {
		assertNestedTypeMovedToTopLevel(
			"1 package p;\n" +
			"1 class StandardSize {\n" +
			"1 	// size\n" +
			"1 	private final int size = 3;\n" +
			"1 	@Deprecated\n" +
			"1 	private String name;\n" +
			"1 	int m() {\n" +
			"1 		return size + name.length();\n" +
			"1 	}\n" +
			"1 	int k(int q) {\n" +
			"1 		return size * q;\n" +
			"1 	}\n" +
			"1 }\n");
	}

	@Test
	public void constantsOfNestedEnumMovedToTopLevel() throws Exception {
		assertNestedTypeMovedToTopLevel(
			"1 package p;\n" +
			"1 enum StandardSize {\n" +
			"1 	// one\n" +
			"1 	SMALL(\"s\") {\n" +
			"1 		int m() {\n" +
			"1 			return 1;\n" +
			"1 		}\n" +
			"1 	},\n" +
			"1 	// two\n" +
			"1 	LARGE(\"l\") {\n" +
			"1 		int m() {\n" +
			"1 			return 2;\n" +
			"1 		}\n" +
			"1 	};\n" +
			"1 	// name\n" +
			"1 	private final String name;\n" +
			"1 	private StandardSize(String name) {\n" +
			"1 		this.name = name;\n" +
			"1 	}\n" +
			"1 	abstract int m();\n" +
			"1 }\n");
	}

	/** Changes the declaration of a class, but none of its members. */
	private void assertMembersKeepHistory(String declaration, String expectedDeclaration) throws Exception {
		String members =
			"0 	/** The size. */\n" +
			"0 	static int size = 1;\n" +
			"0 	/** Adds the size. */\n" +
			"0 	static int add(int a) {\n" +
			"0 		return a + size;\n" +
			"0 	}\n" +
			"0 }\n";
		String expected = "0 package p;\n" + expectedDeclaration + members;
		r.commit("src/p/A.java", content("0 package p;\n" + declaration + members), "introduce the class");
		r.commit("src/p/A.java", content(expected), "change the declaration of the class");
		assertBlame(expected, "src/p/A.java");
	}

	@Test
	public void classWithNewModifierAndAnnotation() throws Exception {
		assertMembersKeepHistory("0 class A {\n", "1 @Deprecated\n1 final class A {\n");
	}

	@Test
	public void classWithNewAccessModifierAndAnnotation() throws Exception {
		assertMembersKeepHistory("0 class A {\n", "1 @Deprecated\n1 public class A {\n");
	}

	@Test
	public void classBecomesRecord() throws Exception {
		assertMembersKeepHistory("0 public class A {\n", "1 public record A(int x) {\n");
	}

	@Test
	public void classBecomesEnum() throws Exception {
		assertMembersKeepHistory("0 public class A {\n", "1 public enum A {\n1 	X;\n");
	}

	/**
	 * A release branch moves the file to another source folder, and merges a maintenance branch that changed it in the old one.
	 * The main branch adds an import or members before it merges the release branch.
	 */
	private void assertElementsMissingInMergedBranch(String newImport, String newMembers) throws Exception {
		String oldPath = "src/p/A.java", path = "src/main/java/p/A.java";
		int first = r.commits.size();
		String head = first + " package p;\n", start = first + " class A {\n" + first + " 	int size = 1;\n";
		start += "N 	/** The unit. */\nN 	@Deprecated\nN 	static class Unit {\nN 		// name\nN 		@Deprecated\nN 		String name;\nN 	}\n".replace("N", "" + first);
		String add = first + " 	int add(int a) {\n" + first + " 		return a + size;\n" + first + " 	}\n", changedAdd = add.replace(first + " 		return a", (first + 1) + " 		return 1 + a");
		newImport = newImport.replaceAll("(?m)^", (first + 3) + " ").replaceAll("\\d $", "");
		newMembers = newMembers.replaceAll("(?m)^", (first + 3) + " ").replaceAll("\\d $", "");
		String end = first + " }\n";
		r.commit(oldPath, content(head + start + add + end), "introduce A");
		String release = r.git.getRepository().getBranch();
		r.git.checkout().setCreateBranch(true).setName("maintenance").call();
		r.commit(oldPath, content(head + start + changedAdd + end), "change A in the maintenance branch");
		r.git.checkout().setName(release).call();
		r.rename(oldPath, path, content(head + start + add + end), "move A in the release branch");
		r.git.checkout().setCreateBranch(true).setName("main").call();
		r.commit(path, content(head + newImport + start + add + newMembers + end), "add members in the main branch");
		r.git.checkout().setName(release).call();
		merge("maintenance");
		r.rename(oldPath, path, content(head + start + changedAdd + end), "merge the maintenance branch");
		r.git.checkout().setName("main").call();
		merge(release);
		r.commit(path, content(head + newImport + start + changedAdd + newMembers + end), "merge the release branch");
		assertBlame(head + newImport + start + changedAdd + newMembers + end, path);
	}

	private static final String METHOD = "	/** Subtracts. */\n	int subtract(int a) {\n		// the difference\n		return a - size;\n	}\n";

	@Test
	public void methodMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", METHOD);
	}

	@Test
	public void methodMissingInMergedBranchWithFirstCommit() throws Exception {
		assertElementsMissingInMergedBranch("", METHOD);
	}

	@Test
	public void fieldMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", "	// less\n	@Deprecated\n	int less = 2;\n");
	}

	@Test
	public void fieldWithoutCommentMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", "	int less = 2;\n");
	}

	@Test
	public void emptyMethodMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", "	void less() {\n	}\n");
	}

	@Test
	public void emptyClassMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", "	static class Less {\n	}\n");
	}

	@Test
	public void importMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("import java.util.List;\n", "");
	}

	@Test
	public void classCommentAndNestedClassMissingInMergedBranch() throws Exception {
		r.commit("src/p/B.java", "package p;\nclass B {\n}\n", "first commit");
		assertElementsMissingInMergedBranch("", "	/** Less. */\n	static class Less {\n		int less = 2;\n		int m() {\n			return less;\n		}\n	}\n	// the end\n");
	}

	private void merge(String branch) throws Exception {
		r.git.merge().include(r.git.getRepository().resolve(branch)).setCommit(false).call();
	}
}
