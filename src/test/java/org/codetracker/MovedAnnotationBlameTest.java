package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** An annotation that moves between a class and its methods. RefactoringMiner reports it as a Move Annotation only. */
public class MovedAnnotationBlameTest {
	private static final String PATH = "src/p/A.java";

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

	private static final String ON_CLASS =
			"@Ignore\n" +
			"public class A {\n" +
			"	private int size;\n" +
			"	public String text() {\n" +
			"		return \"a\";\n" +
			"	}\n" +
			"	public void add(int number) {\n" +
			"		size += number;\n" +
			"	}\n" +
			"}\n";
	private static final String ON_METHOD = ON_CLASS.replace("@Ignore\n", "").replace("	public String", "	@Ignore\n	public String");

	private void commit(String text) throws Exception {
		r.commit(PATH, "package p;\n" + text, "commit " + r.commits.size());
	}

	private String last() {
		return r.commits.get(r.commits.size() - 1);
	}

	/** The changes of a history, each with the number of its commit. */
	private String changes(History<?> history) {
		return history.getHistoryInfoList().stream()
				.map(info -> r.commits.indexOf(info.getCommitId()) + " " + info.getChangeList().stream().map(c -> c.getType().getTitle()).sorted().collect(Collectors.joining("+")))
				.collect(Collectors.joining(", "));
	}

	/** Each line in the last commit starts with the number of the commit that it is credited to. */
	private void assertBlame(String expected) throws Exception {
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), last(), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(2 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** Every line is credited to commit 1, except the lines with one of the texts, which commit 2 adds. */
	private static String blame(String text, String... changed) {
		String blame = text.replaceAll("(?m)^(?=.)", "1 ");
		for (String line : changed) {
			blame = blame.replaceAll("(?m)^1 (?=\\s*" + Pattern.quote(line) + ")", "2 ");
		}
		return blame;
	}

	private String classHistory(int line) throws Exception {
		return changes(CodeTracker.classTracker().repository(r.git.getRepository()).filePath(PATH).startCommitId(last())
				.className("A").classDeclarationLineNumber(line).build().track());
	}

	private String methodHistory(int line) throws Exception {
		return changes(CodeTracker.methodTracker().repository(r.git.getRepository()).filePath(PATH).startCommitId(last())
				.methodName("text").methodDeclarationLineNumber(line).build().track());
	}

	/** The history of the annotation in a line. A class is given by its qualified name. */
	private String annotationHistory(int line, String owner, int ownerLine) throws Exception {
		return changes(CodeTracker.annotationTracker().repository(r.git.getRepository()).filePath(PATH).startCommitId(last())
				.methodName(owner).methodDeclarationLineNumber(ownerLine).codeElementType(CodeElementType.ANNOTATION)
				.annotationStartLineNumber(line).annotationEndLineNumber(line).build().track());
	}

	@Test
	public void historiesWhenTheAnnotationMovesToAMethod() throws Exception {
		commit(ON_CLASS);
		commit(ON_METHOD.replace("\"a\"", "\"b\""));
		assertEquals("1 introduced, 2 annotation change", classHistory(2));
		assertEquals("1 introduced, 2 annotation change+body change", methodHistory(5));
		assertEquals("2 introduced", annotationHistory(4, "text", 5));
	}

	@Test
	public void historiesWhenTheAnnotationMovesToTheClass() throws Exception {
		commit(ON_METHOD);
		commit(ON_CLASS.replace("\"a\"", "\"b\""));
		assertEquals("1 introduced, 2 annotation change", classHistory(3));
		assertEquals("1 introduced, 2 annotation change+body change", methodHistory(5));
		assertEquals("2 introduced", annotationHistory(2, "p.A", 3));
	}

	@Test
	public void blameWhenTheAnnotationMovesToAMethod() throws Exception {
		commit(ON_CLASS);
		commit(ON_METHOD);
		assertBlame(blame(ON_METHOD, "@Ignore"));
	}

	@Test
	public void blameWhenTheAnnotationMovesToAMethodWithAnotherBody() throws Exception {
		String after = ON_METHOD.replace("\"a\"", "\"b\"");
		commit(ON_CLASS);
		commit(after);
		assertBlame(blame(after, "@Ignore", "return"));
	}

	@Test
	public void blameWhenTheAnnotationMovesToTwoMethods() throws Exception {
		String after = ON_METHOD.replace("	public void add", "	@Ignore\n	public void add");
		commit(ON_CLASS);
		commit(after);
		assertBlame(blame(after, "@Ignore"));
	}

	@Test
	public void blameWhenTheAnnotationMovesToTheClass() throws Exception {
		commit(ON_METHOD);
		commit(ON_CLASS);
		assertBlame(blame(ON_CLASS, "@Ignore"));
	}

	@Test
	public void blameWhenTheAnnotationMovesToTheClassWithAnotherBody() throws Exception {
		String after = ON_CLASS.replace("\"a\"", "\"b\"");
		commit(ON_METHOD);
		commit(after);
		assertBlame(blame(after, "@Ignore", "return"));
	}
}
