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
}
