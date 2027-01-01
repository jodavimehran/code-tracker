package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The lines of a branch of an if-else-if chain are credited to the commit that added this branch. */
public class ElseBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final String IF = "if (a == 1) {\n\t\t\tfirst();\n\t\t}\n";
	private static final String ELSE_IF = "\t\telse if (a == 2) {\n\t\t\tsecond();\n\t\t}\n";
	private static final String ELSE = "\t\telse {\n\t\t\tother();\n\t\t}\n";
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

	private static String source(String statement) {
		return "package p;\nclass A {\n\tvoid m(int a) {\n\t\tbefore();\n\t\t" + statement + "\t\tafter();\n\t}\n}\n";
	}

	/** Commits the versions of the statement. Each line of the expected last version starts with the number of its commit. */
	private void assertBlame(String expected, String... versions) throws Exception {
		for (String version : versions) {
			r.commit(PATH, source(version), "version " + r.commits.size());
		}
		Repository repository = r.git.getRepository();
		FileTrackerImpl tracker = new FileTrackerImpl(repository, r.commits.get(r.commits.size() - 1), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = versions[versions.length - 1].split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(5 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(' ').append(lines[i].trim()).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	@Test
	public void elseAddedToIf() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else {\n1 other();\n1 }\n",
			IF, IF + ELSE);
	}

	@Test
	public void elseAddedToChain() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"0 else if (a == 2) {\n0 second();\n0 }\n" +
			"1 else {\n1 other();\n1 }\n",
			IF + ELSE_IF, IF + ELSE_IF + ELSE);
	}

	@Test
	public void elseOnLineOfBracketAddedToChain() throws Exception {
		String chain = "if (a == 1) {\n\t\t\tfirst();\n\t\t} else if (a == 2) {\n\t\t\tsecond();\n\t\t}";
		assertBlame(
			"0 if (a == 1) {\n0 first();\n" +
			"0 } else if (a == 2) {\n0 second();\n" +
			"1 } else {\n1 other();\n1 }\n",
			chain + "\n", chain + " else {\n\t\t\tother();\n\t\t}\n");
	}

	@Test
	public void elseWithoutBracketsAddedToChain() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"0 else if (a == 2) {\n0 second();\n0 }\n" +
			"1 else\n1 other();\n",
			IF + ELSE_IF, IF + ELSE_IF + "\t\telse\n\t\t\tother();\n");
	}

	@Test
	public void elseIfAndElseAddedInDifferentCommits() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else if (a == 2) {\n1 second();\n1 }\n" +
			"2 else {\n2 other();\n2 }\n",
			IF, IF + ELSE_IF, IF + ELSE_IF + ELSE);
	}

	@Test
	public void lastElseIfAdded() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else if (a == 2) {\n1 second();\n1 }\n",
			IF, IF + ELSE_IF);
	}

	@Test
	public void elseIfAddedBeforeElse() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else if (a == 2) {\n1 second();\n1 }\n" +
			"0 else {\n0 other();\n0 }\n",
			IF + ELSE, IF + ELSE_IF + ELSE);
	}

	@Test
	public void bodyOfElseChanged() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"0 else if (a == 2) {\n0 second();\n0 }\n" +
			"0 else {\n1 other(a);\n0 }\n",
			IF + ELSE_IF + ELSE, IF + ELSE_IF + ELSE.replace("()", "(a)"));
	}

	@Test
	public void lastElseIfBecomesElse() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else {\n0 second();\n0 }\n",
			IF + ELSE_IF, IF + ELSE_IF.replace("else if (a == 2)", "else"));
	}

	/** The else-if is a new statement, and its closing bracket belongs to it. */
	@Test
	public void elseBecomesElseIf() throws Exception {
		assertBlame(
			"0 if (a == 1) {\n0 first();\n0 }\n" +
			"1 else if (a == 2) {\n0 second();\n1 }\n",
			IF + ELSE_IF.replace("else if (a == 2)", "else"), IF + ELSE_IF);
	}
}
