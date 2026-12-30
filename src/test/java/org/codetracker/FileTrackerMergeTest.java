package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Map;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The blame of a file whose changes in two branches are combined by a merge. Each test has a single text for all versions of
 * the file. The first character of a line has the versions with that line, and the commit that its blame must have:
 * <pre>
 * b  all versions                      introduced by the base commit
 * m  main branch and merge             introduced by the main branch
 * s  side branch and merge             introduced by the side branch
 * u  side branch and merge             introduced by the side branch, but credited to the merge, because the class has other
 *                                      modifiers or annotations in the main branch, and is not found in the side branch
 * x  merge                             introduced by the merge
 * k  base, side branch and merge       introduced by the base commit, removed by the main branch, and kept by the merge
 * -  base and main branch              removed by the side branch
 * +  base and side branch              removed by the main branch
 * o  base, main and side branch        removed by the merge
 * </pre>
 */
public class FileTrackerMergeTest {
	private static final String PATH = "src/p/A.java";
	private static final String BASE = "bk-+o", MAIN = "bm-o", SIDE = "bsuk+o", MERGE = "bmsukx";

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

	/** The lines whose first character is one of the tags, without that character. */
	static String version(String[] lines, String tags) {
		StringBuilder version = new StringBuilder();
		for (String line : lines)
			if (tags.indexOf(line.charAt(0)) >= 0)
				version.append(line.substring(1)).append('\n');
		return version.toString();
	}

	private void assertBlame(String... lines) throws Exception {
		String base = r.commit(PATH, version(lines, BASE), "base");
		String mainBranch = r.git.getRepository().getBranch();
		r.git.checkout().setCreateBranch(true).setName("side").call();
		String side = r.commit(PATH, version(lines, SIDE), "side");
		r.git.checkout().setName(mainBranch).call();
		String main = r.commit(PATH, version(lines, MAIN), "main");
		r.git.merge().include(r.git.getRepository().resolve("side")).setCommit(false).call();
		String merge = r.commit(PATH, version(lines, MERGE), "merge");
		assertEquals(2, r.git.log().setMaxCount(1).call().iterator().next().getParentCount());

		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), merge, PATH);
		tracker.blame();
		Map<String, String> tags = Map.of(base, "b", main, "m", side, "s", merge, "x");
		StringBuilder expected = new StringBuilder(), actual = new StringBuilder();
		int lineNumber = 0;
		for (String line : lines) {
			if (MERGE.indexOf(line.charAt(0)) < 0)
				continue;
			lineNumber++;
			String text = line.substring(1);
			if (text.trim().isEmpty())
				continue;
			History.HistoryInfo<? extends BaseCodeElement> blame = tracker.getBlameInfo().get(lineNumber);
			char tag = line.charAt(0);
			expected.append(tag == 'k' ? 'b' : tag == 'u' ? 'x' : tag).append(text).append('\n');
			actual.append(blame != null ? tags.get(blame.getCommitId()) : "?").append(text).append('\n');
		}
		assertEquals(expected.toString(), actual.toString());
	}

	/** The side branch adds the elements, and the main branch another method. */
	private void assertBlameOfClass(String... elementsBeforeClass) throws Exception {
		String[] lines = {"bclass A {", "b    void n() {", "b        a();", "b    }", "m    void inMain() {", "m        d();", "m    }", "b}"};
		String[] all = new String[elementsBeforeClass.length + lines.length + 2];
		all[0] = "bpackage p;";
		all[1] = "b";
		System.arraycopy(elementsBeforeClass, 0, all, 2, elementsBeforeClass.length);
		System.arraycopy(lines, 0, all, 2 + elementsBeforeClass.length, lines.length);
		assertBlame(all);
	}

	private void assertBlameOfMember(String... member) throws Exception {
		String[] before = {"bpackage p;", "b", "bclass A {", "b    void n() {", "b        a();", "b    }"};
		String[] after = {"m    void inMain() {", "m        d();", "m    }", "b}"};
		String[] all = new String[before.length + member.length + after.length];
		System.arraycopy(before, 0, all, 0, before.length);
		System.arraycopy(member, 0, all, before.length, member.length);
		System.arraycopy(after, 0, all, before.length + member.length, after.length);
		assertBlame(all);
	}

	@Test
	public void importOfTheSideBranch() throws Exception {
		assertBlameOfClass("bimport q.B;", "simport q.C;", "b");
	}

	@Test
	public void commentOfTheClassOfTheSideBranch() throws Exception {
		assertBlameOfClass("s//comment");
	}

	@Test
	public void annotationOfTheClassOfTheSideBranch() throws Exception {
		assertBlameOfClass("u@X");
	}

	@Test
	public void attributeOfTheSideBranch() throws Exception {
		assertBlameOfMember("s    int f = 1;");
	}

	@Test
	public void methodOfTheSideBranch() throws Exception {
		assertBlameOfMember("s    void m() {", "s        b();", "s    }");
	}

	@Test
	public void methodChangedByTheSideBranch() throws Exception {
		assertBlameOfMember("b    void m() {", "b        b();", "-        c1(1);", "s        c1(2);", "b    }");
	}

	@Test
	public void innerClassOfTheSideBranch() throws Exception {
		assertBlameOfMember("s    static class B {", "s        int g;", "s    }");
	}

	@Test
	public void elementsOfTheSideBranch() throws Exception {
		assertBlame("bpackage p;", "b", "bimport q.B;", "simport q.I;", "b", "s//comment", "bclass A {", "s    int f = 1;",
				"b    void n() {", "b        a();", "b    }", "s    void m() {", "s        b();", "s    }",
				"s    static class B {", "s        int g;", "s    }", "m    void inMain() {", "m        d();", "m    }", "b}");
	}

	@Test
	public void elementsOfTheSideBranchThatChangesTheModifiersOfTheClass() throws Exception {
		assertBlame("bpackage p;", "b", "bimport q.B;", "uimport q.I;", "b", "u//comment", "-class A {", "upublic class A {", "u    int f = 1;",
				"b    void n() {", "b        a();", "b    }", "u    void m() {", "u        b();", "u    }",
				"u    static class B {", "u        int g;", "u    }", "m    void inMain() {", "m        d();", "m    }", "b}");
	}

	@Test
	public void elementsOfTheSideBranchWhenTheMainBranchChangesTheModifiersOfTheClass() throws Exception {
		assertBlame("bpackage p;", "b", "bimport q.B;", "uimport q.I;", "b", "u//comment", "+class A {", "mpublic class A {", "u    int f = 1;",
				"b    void n() {", "b        a();", "b    }", "u    void m() {", "u        b();", "u    }",
				"u    static class B {", "u        int g;", "u    }", "m    void inMain() {", "m        d();", "m    }", "b}");
	}

	@Test
	public void statementsOfTheSideBranchThatChangesTheModifiersOfTheClass() throws Exception {
		assertBlame("bpackage p;", "b", "-class A {", "upublic class A {", "u    /** Javadoc. */", "b    void m() {", "b        a();", "u        //side", "u        b();",
				"b        z();", "m        e();", "b    }", "b}");
	}

	@Test
	public void elementsOfTheMainBranch() throws Exception {
		assertBlame("bpackage p;", "b", "bimport q.B;", "mimport q.C;", "b", "m//comment", "m@X", "bclass A {", "m    int f = 1;",
				"b    void n() {", "b        a();", "-        removedInSide();", "b    }",
				"m    static class B {", "m        int g;", "m    }", "b}");
	}

	@Test
	public void elementsAddedByTheMerge() throws Exception {
		assertBlame("bpackage p;", "b", "bimport q.B;", "ximport q.C;", "b", "x//comment", "bclass A {", "x    int f = 1;",
				"b    void n() {", "b        a();", "-        removedInSide();", "b    }",
				"m    void inMain() {", "m        d();", "m    }", "b}");
	}

	/** Both branches change the method, so that no parent of the merge has it unchanged. */
	private void assertBlameOfMethod(String... lines) throws Exception {
		String[] all = new String[lines.length + 4];
		all[0] = "bpackage p;";
		all[1] = "b";
		all[2] = "bclass A {";
		System.arraycopy(lines, 0, all, 3, lines.length);
		all[all.length - 1] = "b}";
		assertBlame(all);
	}

	@Test
	public void statementsOfBothBranches() throws Exception {
		assertBlameOfMethod("b    void m(boolean c) {", "b        a();", "s        b();", "b        if (c) {", "-            c1(1);", "s            c1(2);",
				"b        }", "b        z();", "+        d1(1);", "m        d1(2);", "m        e();", "b    }");
	}

	@Test
	public void statementsOfTheMainBranch() throws Exception {
		assertBlameOfMethod("m    /** Javadoc. */", "m    @X", "b    void m() {", "b        a();", "-        b();", "m        //main", "m        e();", "b    }");
	}

	@Test
	public void statementsChangedByTheMerge() throws Exception {
		assertBlameOfMethod("b    void m() {", "o        a1(1);", "x        a1(2);", "b        z();", "-        b();", "m        e();", "b    }");
	}

	@Test
	public void statementKeptByTheSideBranchOnly() throws Exception {
		assertBlameOfMethod("b    void m() {", "b        a();", "k        b();", "m        e();", "b        z();", "s        d();", "b    }");
	}

	@Test
	public void commentsAndAnnotationsOfAMethodChangedInBothBranches() throws Exception {
		assertBlameOfMethod("s    /** Javadoc. */", "s    @X", "b    void m() {", "b        a();", "s        //side", "s        b();", "m        //main", "m        e();", "b    }");
	}

	/** The merge combines the statements that both branches add to the lambda of a field. */
	@Test
	public void statementsOfBothBranchesInTheLambdaOfAField() throws Exception {
		assertBlame("bpackage p;", "b", "bclass A {", "b    Runnable r = () -> {", "b        a();", "-        c1(1);", "s        c1(2);", "s        if (b()) {",
				"s            c();", "s        }", "b        z();", "m        e();", "x        f();", "b    };", "b}");
	}
}
