package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Method;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The last line of a declaration is a closing bracket only if the declaration ends in an earlier line. */
public class DeclarationBlameTest {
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

	private void commit(String... versions) throws Exception {
		for (String version : versions)
			r.commit(PATH, "abstract class A {\n" + version + "}\n", "commit");
	}

	/**
	 * Commits the versions of the class body, the first one as commit 0, and checks the last one. Each of its lines starts
	 * with the number of the commit that it is credited to.
	 */
	private void assertBlame(String expected, String... versions) throws Exception {
		commit(versions);
		commit(expected.replaceAll("(?m)^\\d ", ""));
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), r.commits.get(versions.length), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(2 + i);
			blame.append(info == null ? "-" : r.commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	/** The number of the commit that the method tracker credits for the declaration of the method in the last commit. */
	private int blameOfMethod(String name, int line) throws Exception {
		History.HistoryInfo<Method> info = CodeTracker.methodTracker().repository(r.git.getRepository()).filePath(PATH)
				.startCommitId(r.commits.get(r.commits.size() - 1)).methodName(name).methodDeclarationLineNumber(line).build().blame();
		return r.commits.indexOf(info.getCommitId());
	}

	@Test
	public void methodWithoutBodyInOneLine() throws Exception {
		assertBlame(
				"1 	abstract void open(Long id);\n" +
				"0 	abstract void close();\n",
				"	abstract void open(Integer id);\n" +
				"	abstract void close();\n");
		assertEquals(1, blameOfMethod("open", 2));
		assertEquals(0, blameOfMethod("close", 3));
	}

	@Test
	public void methodWithBodyInOneLine() throws Exception {
		assertBlame(
				"1 	void open(Long id) { }\n" +
				"0 	void close() { }\n",
				"	void open(Integer id) { }\n" +
				"	void close() { }\n");
	}

	/** The line of a method belongs to its statement, so that no line belongs to the method itself. */
	@Test
	public void methodWithStatementInOneLine() throws Exception {
		assertBlame(
				"0 	int width() { return 1; }\n" +
				"1 	int height() { return 2; }\n" +
				"2 	int depth() { return 3; }\n",
				"	int width() { return 1; }\n" +
				"	int height() { return 1; }\n",
				"	int width() { return 1; }\n" +
				"	int height() { return 2; }\n");
	}

	@Test
	public void methodWithStatementInOneLineInEnumConstant() throws Exception {
		assertBlame(
				"0 	enum Unit {\n" +
				"0 		METER {\n" +
				"0 			int size() { return 1; }\n" +
				"0 		},\n" +
				"0 		MILE {\n" +
				"1 			int size() { return 1609; }\n" +
				"2 			int feet() { return 5280; }\n" +
				"0 		};\n" +
				"0 		abstract int size();\n" +
				"0 	}\n",
				"	enum Unit {\n" +
				"		METER {\n" +
				"			int size() { return 1; }\n" +
				"		},\n" +
				"		MILE {\n" +
				"			int size() { return 1600; }\n" +
				"		};\n" +
				"		abstract int size();\n" +
				"	}\n",
				"	enum Unit {\n" +
				"		METER {\n" +
				"			int size() { return 1; }\n" +
				"		},\n" +
				"		MILE {\n" +
				"			int size() { return 1609; }\n" +
				"		};\n" +
				"		abstract int size();\n" +
				"	}\n");
	}

	@Test
	public void methodWithStatementInOneLineAndAnnotation() throws Exception {
		assertBlame(
				"1 	@Deprecated\n" +
				"0 	int width() { return 1; }\n" +
				"2 	@Deprecated\n" +
				"2 	// the height\n" +
				"2 	int height() { return 2; }\n",
				"	int width() { return 1; }\n",
				"	@Deprecated\n" +
				"	int width() { return 1; }\n");
	}

	/** The line of these methods belongs to their annotation or comment. */
	@Test
	public void methodWithAnnotationOrCommentInOneLine() throws Exception {
		assertBlame(
				"0 	@Deprecated void open() { }\n" +
				"1 	@Deprecated void close() { }\n" +
				"0 	void start() { /* nothing */ }\n" +
				"1 	void stop() { /* nothing */ }\n",
				"	@Deprecated void open() { }\n" +
				"	void start() { /* nothing */ }\n");
	}

	@Test
	public void bodyInTheLastLineOfTheSignature() throws Exception {
		assertBlame(
				"0 	void open(Integer id,\n" +
				"1 			Long name) { }\n",
				"	void open(Integer id,\n" +
				"			String name) { }\n");
	}

	@Test
	public void classInOneLine() throws Exception {
		assertBlame(
				"1 	static class Task extends Thread { }\n" +
				"0 	static class Other { }\n",
				"	static class Task { }\n" +
				"	static class Other { }\n");
	}

	/** Each line has its own commit, like in a method with a body. */
	@Test
	public void methodWithoutBodyInManyLines() throws Exception {
		assertBlame(
				"1 	abstract void open(Long id,\n" +
				"0 			String name)\n" +
				"2 			throws java.io.IOException;\n",
				"	abstract void open(Integer id,\n" +
				"			String name)\n" +
				"			throws Exception;\n",
				"	abstract void open(Long id,\n" +
				"			String name)\n" +
				"			throws Exception;\n");
	}

	@Test
	public void closingBracket() throws Exception {
		assertBlame(
				"1 	void open(Long id) {\n" +
				"0 		start();\n" +
				"0 	}\n" +
				"1 	static class Task extends Thread {\n" +
				"0 		int id;\n" +
				"0 	}\n",
				"	void open(Integer id) {\n" +
				"		start();\n" +
				"	}\n" +
				"	static class Task {\n" +
				"		int id;\n" +
				"	}\n");
		assertEquals(1, blameOfMethod("open", 2));
		assertEquals(0, blameOfMethod("open", 4));
	}

	/** RefactoringMiner does not provide the text of the signature for the members of annotation types. */
	@Test
	public void annotationTypeThatBecomesAnInterface() throws Exception {
		assertBlame(
				"1 	interface Task {\n" +
				"1 		int value()\n" +
				"1 				throws Exception;\n" +
				"0 		String name();\n" +
				"0 	}\n",
				"	@interface Task {\n" +
				"		int value();\n" +
				"		String name();\n" +
				"	}\n");
	}

	/** A line with an annotation and a declaration is credited to the last commit that changed one of them. */
	@Test
	public void annotatedMethodWithNewSignature() throws Exception {
		assertBlame(
				"1 	@Override public void execute() {\n" +
				"0 		start();\n" +
				"0 	}\n" +
				"1 	@Override public void data(int id, Long size) {\n" +
				"0 		read(id);\n" +
				"0 	}\n" +
				"0 	@Override public void close() {\n" +
				"1 		stop();\n" +
				"0 	}\n",
				"	@Override public void run() {\n" +
				"		start();\n" +
				"	}\n" +
				"	@Override public void data(int id) {\n" +
				"		read(id);\n" +
				"	}\n" +
				"	@Override public void close() {\n" +
				"		end();\n" +
				"	}\n");
	}

	@Test
	public void annotatedMethodWithModifierFirst() throws Exception {
		assertBlame(
				"1 	public @Deprecated String title() {\n" +
				"0 		return read();\n" +
				"0 	}\n",
				"	public @Deprecated String name() {\n" +
				"		return read();\n" +
				"	}\n");
	}

	@Test
	public void annotatedMethodWithoutBody() throws Exception {
		assertBlame(
				"0 	interface Store {\n" +
				"1 		@Deprecated String size(int id, int name);\n" +
				"0 		@Deprecated String width(int id);\n" +
				"0 	}\n",
				"	interface Store {\n" +
				"		@Deprecated String size(int id);\n" +
				"		@Deprecated String width(int id);\n" +
				"	}\n");
	}

	@Test
	public void annotatedConstructor() throws Exception {
		assertBlame(
				"0 	static class Task {\n" +
				"1 		@Deprecated Task(int id, Long size) {\n" +
				"0 			start(id);\n" +
				"0 		}\n" +
				"0 	}\n",
				"	static class Task {\n" +
				"		@Deprecated Task(int id) {\n" +
				"			start(id);\n" +
				"		}\n" +
				"	}\n");
	}

	@Test
	public void annotatedMethodOfAnAnonymousClass() throws Exception {
		assertBlame(
				"0 	void open() {\n" +
				"1 		submit(new Named() {\n" +
				"1 			@Override public void execute() {\n" +
				"0 				start();\n" +
				"0 			}\n" +
				"0 		});\n" +
				"0 	}\n",
				"	void open() {\n" +
				"		submit(new Runnable() {\n" +
				"			@Override public void run() {\n" +
				"				start();\n" +
				"			}\n" +
				"		});\n" +
				"	}\n");
	}

	@Test
	public void annotatedClass() throws Exception {
		assertBlame(
				"1 	@Deprecated static class Job {\n" +
				"0 		int id;\n" +
				"0 		int size;\n" +
				"0 	}\n" +
				"1 	@Deprecated class Part extends Thread {\n" +
				"0 		int width;\n" +
				"0 		int height;\n" +
				"0 	}\n",
				"	@Deprecated static class Task {\n" +
				"		int id;\n" +
				"		int size;\n" +
				"	}\n" +
				"	@Deprecated class Part {\n" +
				"		int width;\n" +
				"		int height;\n" +
				"	}\n");
	}

	/** Only the changes of the line with the annotation count. */
	@Test
	public void annotatedMethodWithSignatureInManyLines() throws Exception {
		assertBlame(
				"1 	@Override public void open(Long id,\n" +
				"0 			String name) {\n" +
				"0 		start();\n" +
				"0 	}\n" +
				"0 	@Override public void close(Integer id,\n" +
				"1 			Long name) {\n" +
				"0 		stop();\n" +
				"0 	}\n",
				"	@Override public void open(Integer id,\n" +
				"			String name) {\n" +
				"		start();\n" +
				"	}\n" +
				"	@Override public void close(Integer id,\n" +
				"			String name) {\n" +
				"		stop();\n" +
				"	}\n");
	}

	@Test
	public void declarationAfterAnAnnotationInManyLines() throws Exception {
		assertBlame(
				"0 	@Test(a = 1,\n" +
				"1 			b = 2) public void execute() {\n" +
				"0 		start();\n" +
				"0 	}\n",
				"	@Test(a = 1,\n" +
				"			b = 2) public void run() {\n" +
				"		start();\n" +
				"	}\n");
	}

	@Test
	public void annotationNewerThanTheDeclaration() throws Exception {
		assertBlame(
				"2 	@Override public void execute() {\n" +
				"0 		start();\n" +
				"0 	}\n" +
				"2 	@Named(\"b\") public void close(int id) {\n" +
				"0 		stop();\n" +
				"0 	}\n",
				"	public void run() {\n" +
				"		start();\n" +
				"	}\n" +
				"	@Named(\"a\") public void close() {\n" +
				"		stop();\n" +
				"	}\n",
				"	public void execute() {\n" +
				"		start();\n" +
				"	}\n" +
				"	@Named(\"a\") public void close(int id) {\n" +
				"		stop();\n" +
				"	}\n");
	}

	/** The declaration is in the next line. */
	@Test
	public void annotationsWithoutTheDeclaration() throws Exception {
		assertBlame(
				"0 	@Override\n" +
				"1 	public void execute() {\n" +
				"0 		start();\n" +
				"0 	}\n" +
				"0 	@Override // the end\n" +
				"1 	public void close(int id) {\n" +
				"0 		stop();\n" +
				"0 	}\n" +
				"0 	@Deprecated @Override\n" +
				"1 	public void data(Long id) {\n" +
				"0 		read();\n" +
				"0 	}\n",
				"	@Override\n" +
				"	public void run() {\n" +
				"		start();\n" +
				"	}\n" +
				"	@Override // the end\n" +
				"	public void close() {\n" +
				"		stop();\n" +
				"	}\n" +
				"	@Deprecated @Override\n" +
				"	public void data(Integer id) {\n" +
				"		read();\n" +
				"	}\n");
	}
}
