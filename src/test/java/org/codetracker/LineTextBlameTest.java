package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** File-level blame of the lines that are compared by their text: imports, comments and annotations. */
public class LineTextBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final String CLASS = "class A {\n}\n";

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

	private void commit(String text) throws Exception {
		r.commit(PATH, "package p;\n" + text, "commit " + r.commits.size());
	}

	/** Commits the lines, each starting with the number of the commit that it is credited to, and compares the numbers. */
	private void commitAndAssertBlame(String expected) throws Exception {
		commit(expected.replaceAll("(?m)^\\d ", ""));
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(r.commits.size() - 1), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(2 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	@Test
	public void staticImportOfAnImportedClass() throws Exception {
		commit("import q.Util;\n" + CLASS);
		commitAndAssertBlame(
				"1 import q.Util;\n" +
				"2 import static q.Util.*;\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void importOfAClassWithAStaticImport() throws Exception {
		commit("import static q.Util.*;\n" + CLASS);
		commitAndAssertBlame(
				"2 import q.Util;\n" +
				"1 import static q.Util.*;\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void commentLineThatLosesATrailingSpace() throws Exception {
		commit("/**\n * First.\n */\n" + CLASS);
		commit("/**\n * First.\n * Second. \n */\n" + CLASS);
		commitAndAssertBlame(
				"1 /**\n" +
				"1  * First.\n" +
				"2  * Second.\n" +
				"1  */\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	/** The empty line that commit 2 adds with a trailing space is not the empty line of commit 1. */
	@Test
	public void emptyCommentLineWithATrailingSpace() throws Exception {
		commit("/**\n * First.\n *\n * Second.\n */\n" + CLASS);
		commit("/**\n * First.\n *\n * Second.\n * \n * Third.\n */\n" + CLASS);
		commitAndAssertBlame(
				"1 /**\n" +
				"1  * First.\n" +
				"1  *\n" +
				"1  * Second.\n" +
				"2  * Third.\n" +
				"1  */\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void changedLineOfAnAnnotation() throws Exception {
		commit("@X({\n\t@Y(name = \"n\", value=\"a\"),\n\t@Y(name = \"n\", value=\"b\")\n})\n" + CLASS);
		commitAndAssertBlame(
				"1 @X({\n" +
				"1 	@Y(name = \"n\", value = \"a\"),\n" +
				"2 	@Y(name = \"n\", value = \"c\")\n" +
				"1 })\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void addedAndRemovedLinesOfAnAnnotation() throws Exception {
		commit("@X({\n\t@Y(\"a\"),\n\t@Y(\"b\")\n})\n" + CLASS);
		commit("@X({\n\t@Y(\"a\"),\n\t@Y(\"c\"),\n\t@Y(\"b\")\n})\n" + CLASS);
		commitAndAssertBlame(
				"1 @X({\n" +
				"2 	@Y(\"c\"),\n" +
				"1 	@Y(\"b\")\n" +
				"1 })\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void annotationThatIsWrappedBetweenTwoChanges() throws Exception {
		commit("@X(a = 1, b = 2,\n\tc = 3)\n" + CLASS);
		commit("@X(a = 1, b = 2,\n\tc = 4)\n" + CLASS);
		commit("@X(\n\ta = 1, b = 2,\n\tc = 4)\n" + CLASS);
		commitAndAssertBlame(
				"1 @X(\n" +
				"1 	a = 1, b = 2,\n" +
				"2 	c = 4,\n" +
				"4 	d = 5)\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void annotationThatGetsItsFirstMembers() throws Exception {
		commit("@X\n" + CLASS);
		commitAndAssertBlame(
				"2 @X(\n" +
				"2 	a = 1\n" +
				"2 )\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	/** No name or value of the annotation changes. */
	@Test
	public void changedOperatorInAnAnnotation() throws Exception {
		commit("@X(\n\ta = B.C + B.D\n)\n" + CLASS);
		commitAndAssertBlame(
				"2 @X(\n" +
				"2 	a = B.C - B.D\n" +
				"2 )\n" +
				"1 class A {\n" +
				"1 }\n");
	}

	@Test
	public void changedLineOfATextBlockInAnAnnotation() throws Exception {
		commit("@X(value = \"\"\"\n\tselect a\n\tfrom b\n\t\"\"\")\n" + CLASS);
		commitAndAssertBlame(
				"1 @X(value = \"\"\"\n" +
				"1 	select a\n" +
				"2 	from c\n" +
				"1 	\"\"\")\n" +
				"1 class A {\n" +
				"1 }\n");
	}
}
