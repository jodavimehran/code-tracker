package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The blame of the statements inside a lambda or pipeline, which was an anonymous class or loop in an earlier commit. The
 * lines of the statement at that commit are aligned with its lines in the start commit, which may have changed in between.
 */
public class NestedMappingBlameTest {
	private static final String PATH = "src/p/A.java";
	private static final int NOT_CHECKED = -1;
	/** The last line has the same text in the lambda, and stays credited to the commit that introduced it. */
	private static final String[] ANONYMOUS = {
			"Collections.sort(list, new Comparator<String>() {",
			"	@Override",
			"	public int compare(String a, String b) {",
			"		int i = order(a);",
			"		int j = order(b);",
			"		return (i < j) ? -1 : (i > j) ? 1 : 0;",
			"	}",
			"});"};
	private static final String[] LAMBDA = {
			"Collections.sort(list, (a, b) -> {",
			"	int i = order(a);",
			"	int j = order(b);",
			"	return (i < j) ? -1 : (i > j) ? 1 : 0;",
			"});"};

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

	/** Commits the versions, the first one as commit 0, and checks the commit that each line of the last version is credited to. */
	private void assertBlame(int[] expected, String[]... versions) throws Exception {
		List<String> commits = new ArrayList<>();
		for (int i = 0; i < versions.length; i++) {
			StringBuilder text = new StringBuilder("package p;\n\nimport java.util.*;\n\nclass A {\n\tvoid m(List<String> list) {\n");
			for (String line : versions[i])
				text.append("\t\t").append(line).append('\n');
			text.append("\t}\n\n\tint order(String s) {\n\t\treturn s.length();\n\t}\n}\n");
			commits.add(r.commit(PATH, text.toString(), "commit " + i));
		}
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), commits.get(commits.size() - 1), PATH);
		tracker.blame();
		StringBuilder expectedBlame = new StringBuilder(), blame = new StringBuilder();
		String[] last = versions[versions.length - 1];
		for (int i = 0; i < last.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(7 + i);
			assertNotNull(info, last[i]);
			if (expected[i] == NOT_CHECKED)
				continue;
			expectedBlame.append(expected[i]).append(' ').append(last[i]).append('\n');
			blame.append(commits.indexOf(info.getCommitId())).append(' ').append(last[i]).append('\n');
		}
		assertEquals(expectedBlame.toString(), blame.toString());
	}

	@Test
	public void linesBeforeAndAfterTheNestedStatementsChangedLater() throws Exception {
		assertBlame(new int[] {2, 0, 0, 3, 0}, ANONYMOUS, LAMBDA,
				new String[] {"list.sort((a, b) -> {", LAMBDA[1], LAMBDA[2], LAMBDA[3], LAMBDA[4]},
				new String[] {"list.sort((a, b) -> {", LAMBDA[1], LAMBDA[2], "	return Integer.compare(i, j);", LAMBDA[4]});
	}

	@Test
	public void lineAddedLaterBeforeTheNestedStatements() throws Exception {
		assertBlame(new int[] {1, 2, 0, 0, 0, 0}, ANONYMOUS, LAMBDA,
				new String[] {LAMBDA[0], "	System.out.println(a);", LAMBDA[1], LAMBDA[2], LAMBDA[3], LAMBDA[4]});
	}

	@Test
	public void lineRemovedLaterBeforeTheNestedStatements() throws Exception {
		String print = "	System.out.println(a);";
		assertBlame(new int[] {1, 0, 0, 0, 0},
				new String[] {ANONYMOUS[0], ANONYMOUS[1], ANONYMOUS[2], "	" + print, ANONYMOUS[3], ANONYMOUS[4], ANONYMOUS[5], ANONYMOUS[6], ANONYMOUS[7]},
				new String[] {LAMBDA[0], print, LAMBDA[1], LAMBDA[2], LAMBDA[3], LAMBDA[4]},
				LAMBDA);
	}

	@Test
	public void lambdaInOneLine() throws Exception {
		//credited to the first commit, because the end line of a lambda is handled as its closing bracket
		assertBlame(new int[] {NOT_CHECKED}, new String[] {
				"Collections.sort(list, new Comparator<String>() {",
				"	@Override",
				"	public int compare(String a, String b) {",
				"		return order(a) - order(b);",
				"	}",
				"});"},
				new String[] {"Collections.sort(list, (a, b) -> { return order(a) - order(b); });"});
	}

	@Test
	public void loopReplacedWithPipelineThatChangedLater() throws Exception {
		assertBlame(new int[] {2, 0, 0, 1}, new String[] {
				"for (String s : list) {",
				"	System.out.println(s);",
				"	System.err.println(order(s));",
				"}"},
				new String[] {"list.forEach(s -> {", "	System.out.println(s);", "	System.err.println(order(s));", "});"},
				new String[] {"list.stream().forEach(s -> {", "	System.out.println(s);", "	System.err.println(order(s));", "});"});
	}

	@Test
	public void lambdaInsideTheLambda() throws Exception {
		assertBlame(new int[] {1, 0, 0, 0, 0, 0, 0, 0}, new String[] {
				"run(list, new Comparator<String>() {",
				"	@Override",
				"	public int compare(String a, String b) {",
				"		list.forEach(c -> {",
				"			if (order(c) > 5) {",
				"				System.out.println(c);",
				"			}",
				"		});",
				"		return order(a) - order(b);",
				"	}",
				"});"},
				new String[] {
				"run(list, (a, b) -> {",
				"	list.forEach(c -> {",
				"		if (order(c) > 5) {",
				"			System.out.println(c);",
				"		}",
				"	});",
				"	return order(a) - order(b);",
				"});"});
	}

	/** The lines of the inner anonymous class belong to its method, and not to the lambda. */
	@Test
	public void anonymousClassInsideTheLambda() throws Exception {
		assertBlame(new int[] {1, 0, NOT_CHECKED, NOT_CHECKED, NOT_CHECKED, 0, 0, 0}, new String[] {
				"run(list, new Comparator<String>() {",
				"	@Override",
				"	public int compare(String a, String b) {",
				"		submit(new Runnable() {",
				"			public void run() {",
				"				System.out.println(a);",
				"			}",
				"		});",
				"		return order(a) - order(b);",
				"	}",
				"});"},
				new String[] {
				"run(list, (a, b) -> {",
				"	submit(new Runnable() {",
				"		public void run() {",
				"			System.out.println(a);",
				"		}",
				"	});",
				"	return order(a) - order(b);",
				"});"});
	}

	private static final String[] ANONYMOUS_LONG_CALL = {
			"run(list, new Comparator<String>() {",
			"	@Override",
			"	public int compare(String a, String b) {",
			"		log(a,",
			"				first(b),",
			"				second(b),",
			"				third(b));",
			"		return order(a) - order(b);",
			"	}",
			"});"};
	private static final String[] LAMBDA_LONG_CALL = {
			"run(list, (a, b) -> {",
			"	log(a,",
			"			first(b),",
			"			second(b),",
			"			third(b));",
			"	return order(a) - order(b);",
			"});"};

	@Test
	public void statementInManyLines() throws Exception {
		assertBlame(new int[] {1, 0, 0, 0, 0, 0, 0}, ANONYMOUS_LONG_CALL, LAMBDA_LONG_CALL);
	}

	@Test
	public void statementInManyLinesThatChangedWithTheLambda() throws Exception {
		String[] lambda = LAMBDA_LONG_CALL.clone();
		lambda[2] = "			other(b),";
		assertBlame(new int[] {1, 0, 1, 0, 0, 0, 0}, ANONYMOUS_LONG_CALL, lambda);
	}

	@Test
	public void statementInManyLinesThatChangedLater() throws Exception {
		String[] changed = LAMBDA_LONG_CALL.clone();
		changed[2] = "			other(b),";
		changed[4] = "			last(b));";
		assertBlame(new int[] {1, 0, 2, 0, 2, 0, 0}, ANONYMOUS_LONG_CALL, LAMBDA_LONG_CALL, changed);
	}

	@Test
	public void statementInManyLinesThatChangedBefore() throws Exception {
		String[] changed = ANONYMOUS_LONG_CALL.clone();
		changed[4] = "				initial(b),";
		assertBlame(new int[] {2, 0, 1, 0, 0, 0, 0}, changed, ANONYMOUS_LONG_CALL, LAMBDA_LONG_CALL);
	}

	@Test
	public void compositeStatementsThatChangedLater() throws Exception {
		String[] anonymous = {
				"run(list, new Comparator<String>() {",
				"	@Override",
				"	public int compare(String a, String b) {",
				"		if (order(a) > 5) {",
				"			System.out.println(a);",
				"		}",
				"		if (order(b) > 7) {",
				"			System.err.println(b);",
				"		}",
				"		return order(a) - order(b);",
				"	}",
				"});"};
		String[] lambda = {
				"run(list, (a, b) -> {",
				"	if (order(a) > 5) {",
				"		System.out.println(a);",
				"	}",
				"	if (order(b) > 7) {",
				"		System.err.println(b);",
				"	}",
				"	return order(a) - order(b);",
				"});"};
		String[] changed = lambda.clone();
		changed[0] = "execute(list, (a, b) -> {";
		//its closing bracket is credited to the commit of the lambda, because the changed line is not aligned
		changed[4] = "	if (order(b) > 8) {";
		assertBlame(new int[] {2, 0, 0, 0, 2, 0, NOT_CHECKED, 0, 0}, anonymous, lambda, changed);
	}

	@Test
	public void unchangedLambda() throws Exception {
		assertBlame(new int[] {1, 0, 0, 0, 0}, ANONYMOUS, LAMBDA);
	}
}
