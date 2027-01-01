package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The methods and fields in the body of an enum constant are followed like those of any other anonymous class. */
public class EnumConstantBlameTest {
	/** The constants have a method with the same signature. */
	private static final String COMPONENT =
			"1 enum Component {\n" +
			"1 	USER {\n" +
			"1 		int limit = 3;\n" +
			"1 		@Override public String url(String value) {\n" +
			"1 			// the user comes first\n" +
			"1 			if (value.length() > limit) {\n" +
			"1 				stop();\n" +
			"1 			}\n" +
			"1 			return \"http://\" + value;\n" +
			"1 		}\n" +
			"1 	},\n" +
			"1 	QUERY {\n" +
			"1 		int size = 5;\n" +
			"1 		@Override public String url(String value) {\n" +
			"1 			return \"http://host?\" + value;\n" +
			"1 		}\n" +
			"1 	};\n" +
			"1 	abstract String url(String value);\n" +
			"1 }\n";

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

	/**
	 * Commits the enum COMPONENT in the package p and then the expected content, in the package of the new path.
	 * Each line of the expected content starts with the number of the commit that it is credited to.
	 */
	private void assertBlame(String newPath, String expected) throws Exception {
		String path = "src/p/Component.java";
		r.commit(path, "package p;\n" + content(COMPONENT), "commit 1");
		if (newPath.equals(path))
			r.commit(path, content(expected), "commit 2");
		else
			r.rename(path, newPath, content(expected), "commit 2");
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(2), newPath);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(1 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	private static String content(String expected) {
		return expected.replaceAll("(?m)^\\d ", "");
	}

	private static String replace(String text, String line, String newLine) {
		assertEquals(1, text.split(java.util.regex.Pattern.quote(line), -1).length - 1, line);
		return text.replace(line, newLine);
	}

	@Test
	public void movedEnum() throws Exception {
		assertBlame("src/q/Component.java", "2 package q;\n" + COMPONENT);
	}

	@Test
	public void renamedEnum() throws Exception {
		assertBlame("src/p/Part.java", "1 package p;\n" + replace(COMPONENT, "1 enum Component", "2 enum Part"));
	}

	@Test
	public void movedEnumWithChangedBodies() throws Exception {
		String expected = replace(COMPONENT, "1 		int limit = 3;", "2 		int limit = 4;");
		expected = replace(expected, "1 			return \"http://host?\" + value;", "2 			return \"https://host?\" + value;");
		assertBlame("src/q/Component.java", "2 package q;\n" + expected);
	}

	@Test
	public void renamedMethods() throws Exception {
		assertBlame("src/p/Component.java", "1 package p;\n" + COMPONENT
				.replace("1 		@Override public String url(", "2 		@Override public String link(")
				.replace("1 	abstract String url(", "2 	abstract String link("));
	}

	@Test
	public void renamedParameter() throws Exception {
		String expected = replace(COMPONENT, "1 			// the user comes first\n1 			if (value.", "1 			// the user comes first\n2 			if (text.");
		expected = replace(expected, "1 			return \"http://\" + value;", "2 			return \"http://\" + text;");
		expected = expected.replaceFirst("1 (.*) url\\(String value", "2 $1 url(String text");
		assertBlame("src/p/Component.java", "1 package p;\n" + expected);
	}

	/** The methods of two constants are told apart by the name of the constant (RefactoringMiner #1287). */
	@Test
	public void newConstantWithTheMethodOfTheOtherConstants() throws Exception {
		assertBlame("src/p/Component.java", "1 package p;\n" + replace(COMPONENT, "1 	QUERY {\n",
				"2 	PATH {\n" +
				"2 		int depth = 7;\n" +
				"2 		@Override public String url(String value) {\n" +
				"2 			return \"http://host/\" + value;\n" +
				"2 		}\n" +
				"2 	},\n" +
				"1 	QUERY {\n"));
	}

	/** The body of the new constant has the same fields and methods as that of the removed one. */
	@Test
	public void constantReplacedByAnotherOne() throws Exception {
		String query = COMPONENT.substring(COMPONENT.indexOf("1 	QUERY"), COMPONENT.indexOf("1 	abstract"));
		assertBlame("src/p/Component.java", "1 package p;\n" + replace(COMPONENT, query,
				"2 	FRAGMENT {\n" +
				"2 		int size = 5;\n" +
				"2 		@Override public String url(String value) {\n" +
				"2 			return encode(value, size);\n" +
				"2 		}\n" +
				"2 	};\n"));
	}
}
