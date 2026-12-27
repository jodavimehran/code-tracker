package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.UMLModel;

/** Online forward method tracking parses only the commits whose diff touches a followed method, with backward's history. */
public class MethodForwardSkipTest {
	@TempDir
	Path dir;

	/** The git source, counting the files it parses by version, for the walk and for backward's steps. */
	private static class ParseCountingGitSource extends MethodForwardGitSource {
		//backward's step parses the two versions with two threads
		final Map<String, Integer> parses = new ConcurrentHashMap<>();

		ParseCountingGitSource(Repository repository, String startCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
			super(repository, startCommitId, filePath, methodName, methodDeclarationLineNumber);
		}

		@Override
		UMLModel parse(String commitId, Set<String> filePaths) throws Exception {
			parses.merge(commitId + " " + new TreeSet<>(filePaths), 1, Integer::sum);
			return super.parse(commitId, filePaths);
		}
	}

	/** The git source, counting the models and commit models read by commit, and keeping the lists the walk asked for. */
	private static class CountingSource implements MethodForwardWalk.Source {
		private final ParseCountingGitSource source;
		final Map<String, Integer> parsed = new LinkedHashMap<>();
		final Map<String, Integer> parentParsed = new LinkedHashMap<>();
		final Map<String, Integer> commitModels = new LinkedHashMap<>();
		final Map<String, List<String>> lists = new LinkedHashMap<>();

		CountingSource(ParseCountingGitSource source) {
			this.source = source;
		}

		public List<String> log(String commitId, String filePath, String sinceCommitId) throws Exception {
			List<String> list = source.log(commitId, filePath, sinceCommitId);
			lists.put(commitId + " " + filePath + " " + sinceCommitId, list);
			return list;
		}
		public String firstDeletion(String startCommitId, String endCommitId, String filePath) throws Exception { return source.firstDeletion(startCommitId, endCommitId, filePath); }
		public List<MethodForwardWalk.MergeIntoOtherFolder> mergesIntoOtherFolder(String startCommitId, String endCommitId, Method method) throws Exception { return source.mergesIntoOtherFolder(startCommitId, endCommitId, method); }
		public SourceFolderMove sourceFolderMove(String mergeCommitId, Method inMerge) throws Exception { return source.sourceFolderMove(mergeCommitId, inMerge); }
		public String parentId(String commitId) throws Exception { return source.parentId(commitId); }
		public Version version(String commitId) throws Exception { return source.version(commitId); }
		public String content(String commitId, String filePath, boolean parent) throws Exception { return source.content(commitId, filePath, parent); }
		public MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method method, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception {
			return source.backwardStep(changeHistory, method, commitId, historyReport);
		}

		public UMLModel model(String commitId, String filePath) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return source.model(commitId, filePath);
		}

		public UMLModel parentModel(String commitId, String filePath) throws Exception {
			parentParsed.merge(commitId, 1, Integer::sum);
			return source.parentModel(commitId, filePath);
		}

		public AbstractTracker.CommitModel commitModel(String commitId) throws Exception {
			commitModels.merge(commitId, 1, Integer::sum);
			return source.commitModel(commitId);
		}
	}

	private static class Tracked {
		final History<Method> history;
		final CountingSource source;

		Tracked(History<Method> history, CountingSource source) {
			this.history = history;
			this.source = source;
		}
	}

	private static Tracked forward(Repository repository, String start, String end, String path, String name, int line) throws Exception {
		CountingSource source = new CountingSource(new ParseCountingGitSource(repository, start, path, name, line));
		return new Tracked(new MethodForwardTrackerImpl(repository, start, end, path, name, line).track(source), source);
	}

	/**
	 * The commit was not parsed: neither its parent's file nor its own, except the last commit of the list, whose file gives
	 * the methods of the end nodes when the commits before it were skipped.
	 */
	private static void assertSkipped(CountingSource source, String commitId, boolean last) {
		String parsed = "models " + source.parsed + ", parents " + source.parentParsed;
		assertFalse(source.parentParsed.containsKey(commitId), commitId + " " + parsed);
		assertTrue(source.parsed.getOrDefault(commitId, 0) <= (last ? 1 : 0), commitId + " " + parsed);
	}

	private static void assertParsed(CountingSource source, String commitId) {
		assertTrue(source.parentParsed.containsKey(commitId), commitId + " models " + source.parsed + ", parents " + source.parentParsed);
	}

	/** The nodes of a history with their lines, and its edges with their change types. */
	private static Set<String> graph(History<Method> history) {
		Set<String> graph = new TreeSet<>();
		for (Method node : history.getGraph().getNodeList())
			graph.add("NODE " + node + " " + node.getLocation().getStartLine() + "-" + node.getLocation().getEndLine());
		for (History.HistoryInfo<Method> info : history.getHistoryInfoList())
			info.getChangeList().forEach(change -> graph.add("CHANGE " + info.getCommitId() + " " + change.getType().getTitle()));
		return graph;
	}

	private static String javaClass(String className, String mAnnotation, String mBody, String nBody, boolean mFirst) {
		String m = (mAnnotation.isEmpty() ? "" : "    " + mAnnotation + "\n") + "    void m() {\n        " + mBody + "\n    }\n";
		String n = "    void n() {\n        " + nBody + "\n    }\n";
		return "package p;\n\npublic class " + className + " {\n" + (mFirst ? m + "\n" + n : n + "\n" + m) + "}\n";
	}

	@Test
	public void javaMethodThroughReorderAnnotationAndClassRename() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass("A", "", "a();", "x();", true), "introduce m and n");
			String c2 = r.commit(path, javaClass("A", "", "a();", "y();", true), "change n");
			String c3 = r.commit(path, javaClass("A", "", "b();", "y();", true), "change m");
			String c4 = r.commit(path, javaClass("A", "", "b();", "z();", true), "change n");
			String c5 = r.commit(path, javaClass("A", "", "b();", "z();", false), "move m after n");
			String c6 = r.commit(path, javaClass("A", "", "b();", "w();", false), "change n");
			String c7 = r.commit(path, javaClass("A", "@Deprecated", "b();", "w();", false), "annotate m");
			String c8 = r.commit(path, javaClass("A", "@Deprecated", "b();", "v();", false), "change n");
			String c9 = r.commit(path, javaClass("B", "@Deprecated", "b();", "v();", false), "rename the class");
			String c10 = r.commit(path, javaClass("B", "@Deprecated", "b();", "u();", false), "change n");
			Tracked forward = forward(r.git.getRepository(), c1, c10, path, "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c10, path, "m", 9).track();

			assertEquals(graph(backward), graph(forward.history));
			for (String untouched : new String[] {c2, c4, c6, c8, c10})
				assertSkipped(forward.source, untouched, untouched.equals(c10));
			for (String touched : new String[] {c3, c5, c7, c9})
				assertParsed(forward.source, touched);
		}
	}

	@Test
	public void removalThatLeavesAnAnnotationOnTheMethodIsParsed() throws Exception {
		//junit4 a6368e40: the commit removes c but keeps its annotation, which then annotates m
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c = "    @Deprecated\n    void c() {\n        x();\n    }\n\n";
			String m = "    void m() {\n        a();\n    }\n";
			String c1 = r.commit(path, "package p;\n\npublic class A {\n" + c + m + "}\n", "introduce c and m");
			String c2 = r.commit(path, "package p;\n\npublic class A {\n    @Deprecated\n" + m + "}\n", "remove c");
			Tracked forward = forward(r.git.getRepository(), c1, c2, path, "m", 9);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c2, path, "m", 5).track();

			assertEquals(graph(backward), graph(forward.history));
			assertParsed(forward.source, c2);
		}
	}

	@Test
	public void mergeThatLeavesTheMethodsAloneIsSkipped() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, "/* v1 */\n\n" + javaClass("A", "", "a();", "x();", true), "introduce m and n");
			String c2 = r.commit(path, "/* v1 */\n\n" + javaClass("A", "", "b();", "x();", true), "change m");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			String c3 = r.commit(path, "/* v2 */\n\n" + javaClass("A", "", "b();", "x();", true), "change the header on master");
			r.git.checkout().setName("side").call();
			r.commit(path, "/* v1 */\n\n" + javaClass("A", "", "b();", "y();", true), "change n on side");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c5 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c1, c5, path, "m", 6);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c5, path, "m", 6).track();

			assertEquals(graph(backward), graph(forward.history));
			//after c2 the lineage of m's first body is not present, and the merge neither touches m nor writes its name
			assertSkipped(forward.source, c3, false);
			assertSkipped(forward.source, c5, true);
		}
	}

	private static String javaClass(String... methods) {
		return "package p;\n\npublic class A {\n" + String.join("\n", methods) + "}\n";
	}

	private static String method(String name, String body) {
		return "    void " + name + "() {\n        " + body + "\n    }\n";
	}

	@Test
	public void commitThatGivesBackTheMethodOfALineageNotPresentIsParsed() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass(method("m", "a();"), method("n", "x();")), "introduce m and n");
			r.commit(path, javaClass(method("k", "a();"), method("n", "x();")), "rename m to k");
			r.commit(path, javaClass(method("k", "a();"), method("n", "x();"), method("m", "b();")), "add another m");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.commit(path, javaClass(method("k", "a();"), method("n", "y();"), method("m", "b();")), "change n on master");
			r.git.checkout().setName("side").call();
			String side = r.commit(path, javaClass(method("k", "a();"), method("n", "x();"), method("m", "a();")), "give the other m the first body of m on side");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c6 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c1, c6, path, "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c6, path, "k", 4).track();

			//the side commit writes no name, but it changes the other m into the first m, whose lineage backward's step ends there
			//(a body change of the other m): skipped, the lineage would come back at the merge, from the side parent
			assertParsed(forward.source, side);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	@Test
	public void mergeWhoseOtherParentHasTheMethodNeedsNoCommitModel() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass(method("m", "a();"), method("n", "x();")), "introduce m and n");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.commit(path, javaClass(method("m", "a();"), method("n", "y();")), "change n on master");
			r.git.checkout().setName("side").call();
			r.commit(path, javaClass(method("m", "b();"), method("n", "x();")), "change m on side");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c4 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c1, c4, path, "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c4, path, "m", 4).track();

			//at the merge the first parent's m has no successor: backward's step from the merge's m follows the side parent
			assertFalse(forward.source.commitModels.containsKey(c4), "commit models " + forward.source.commitModels);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	@Test
	public void mergeWhoseOtherParentChangedTheSignatureNeedsNoCommitModel() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass(method("m", "a();"), method("n", "x();")), "introduce m and n");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.commit(path, javaClass(method("m", "a();"), method("n", "y();")), "change n on master");
			r.git.checkout().setName("side").call();
			r.commit(path, javaClass(method("m", "a();").replace("m()", "m(int i)"), method("n", "x();")), "add a parameter to m on side");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c4 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c1, c4, path, "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c4, path, "m", 4).track();

			//at the merge only the diff of the file relates the first parent's m() to m(int), which backward follows to the side parent
			assertFalse(forward.source.commitModels.containsKey(c4), "commit models " + forward.source.commitModels);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	@Test
	public void commitOfABranchOlderThanTheStartIsNotInTheList() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			r.commit(path, javaClass(method("n", "x();")), "introduce n");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("older").call();
			String c2 = r.commit(path, javaClass(method("n", "x();"), method("m", "a();")), "introduce m");
			r.git.checkout().setName("older").call();
			String older = r.commit(path, javaClass(method("n", "y();")), "change n on a branch that does not have m");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("older")).setMessage("merge older").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c4 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c2, c4, path, "m", 8);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c4, path, "m", 8).track();

			//the commit does not descend from the start: the walk would find m missing there and lose it
			assertFalse(forward.source.lists.values().stream().anyMatch(list -> list.contains(older)), "lists " + forward.source.lists);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	@Test
	public void fileMovedAwayOnAMergedBranchGivesAnEmptyList() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String other = "src/p/O.java";
			r.commit(other, "package p;\n\npublic class O {\n}\n", "introduce O");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.commit(other, "package p;\n\npublic class O {\n    int o;\n}\n", "change O on master");
			r.git.checkout().setName("side").call();
			String c3 = r.commit("src/p/A.java", javaClass("A", "", "a();", "x();", true), "introduce m on side");
			r.rename("src/p/A.java", "src/p/B.java", javaClass("B", "", "a();", "x();", true), "rename A to B on side");
			r.git.checkout().setName(main).call();
			MergeResult merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side").call();
			assertTrue(merge.getMergeStatus().isSuccessful(), merge.toString());
			String c6 = merge.getNewHead().getName();
			Tracked forward = forward(r.git.getRepository(), c3, c6, "src/p/A.java", "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c6, "src/p/B.java", "m", 4).track();

			//git log c6 -- A.java is empty (the merge is TREESAME to master for A.java), which sends the walk to the deletion of A.java
			assertEquals(Collections.emptyList(), forward.source.lists.get(c6 + " src/p/A.java " + c3), "lists " + forward.source.lists);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	@Test
	public void eachVersionOfTheFileIsParsedOnce() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass(method("m", "a();"), method("n", "x();")), "introduce m and n");
			String c2 = r.commit(path, javaClass(method("m", "b();"), method("n", "x();")), "change m");
			Tracked forward = forward(r.git.getRepository(), c1, c2, path, "m", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c2, path, "m", 4).track();

			//the walk, its diff and backward's step at c2 read the same two versions
			assertTrue(forward.source.source.parses.values().stream().allMatch(count -> count == 1), "parses " + forward.source.source.parses);
			assertEquals(graph(backward), graph(forward.history));
		}
	}

	private static String cFile(String totalBody, String otherBody) {
		return "#include <stdio.h>\n\n/* the total */\nint total(int a, int b)\n{\n\t" + totalBody + "\n}\n\nint other(int a)\n{\n\t" + otherBody + "\n}\n";
	}

	@Test
	public void cFunction() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/total.c";
			String c1 = r.commit(path, cFile("return a + b;", "return a;"), "introduce total and other");
			String c2 = r.commit(path, cFile("return a + b;", "return a + 1;"), "change other");
			String c3 = r.commit(path, cFile("return b + a;", "return a + 1;"), "change total");
			String c4 = r.commit(path, cFile("return b + a;", "return a + 2;"), "change other");
			Tracked forward = forward(r.git.getRepository(), c1, c4, path, "total", 4);
			History<Method> backward = new MethodTrackerImpl(r.git.getRepository(), c4, path, "total", 4).track();

			assertEquals(graph(backward), graph(forward.history));
			assertSkipped(forward.source, c2, false);
			assertSkipped(forward.source, c4, true);
			assertParsed(forward.source, c3);
		}
	}
}
