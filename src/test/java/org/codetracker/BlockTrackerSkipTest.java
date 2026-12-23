package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Block;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.UMLModel;

/** Online block tracking parses only the commits whose diff touches the method of the block, with the same history. */
public class BlockTrackerSkipTest {
	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingBlockTracker extends BlockTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingBlockTracker(Repository repository, String startCommitId, String filePath, String methodName, int methodLine, int startLine, int endLine) {
			super(repository, startCommitId, filePath, methodName, methodLine, CodeElementType.IF_STATEMENT, startLine, endLine, startLine);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String before, String inIf, String nBody) {
		return "package p;\n\npublic class A {\n    void m(boolean c) {\n        " + before + "\n        if (c) {\n            " + inIf
				+ "\n        }\n    }\n\n    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** For each commit of the history, its change types. */
	private static Map<String, Set<String>> changes(History<Block> history) {
		Map<String, Set<String>> changes = new LinkedHashMap<>();
		for (History.HistoryInfo<Block> info : history.getHistoryInfoList())
			changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
					.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
		return changes;
	}

	@Test
	public void ifStatementOfAJavaMethod() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass("a();", "x();", "p();"), "introduce m and n");
			String c2 = r.commit(path, javaClass("a();", "x();", "q();"), "change n");
			String c3 = r.commit(path, javaClass("a();", "x();", "r();"), "change n");
			String c4 = r.commit(path, javaClass("a();", "y();", "r();"), "change the if statement");
			String c5 = r.commit(path, javaClass("a();", "y();", "s();"), "change n");
			String c6 = r.commit(path, javaClass("a();", "y();", "t();"), "change n");
			String c7 = r.commit(path, javaClass("b();", "y();", "t();"), "change m outside the if statement");
			String c8 = r.commit(path, javaClass("b();", "y();", "u();"), "change n");
			CountingBlockTracker tracker = new CountingBlockTracker(r.git.getRepository(), c8, path, "m", 4, 6, 8);
			History<Block> history = tracker.track();

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c4, Set.of(Change.Type.BODY_CHANGE.getTitle()));
			expected.put(c1, Set.of(Change.Type.INTRODUCED.getTitle()));
			assertEquals(expected, changes(history));
			//c7 and c4 touch m, so that c6 and c3 are read once, as their parents, also after the block changes in c4
			assertEquals(1, tracker.parsed.getOrDefault(c6, 0), tracker.parsed.toString());
			assertEquals(1, tracker.parsed.getOrDefault(c3, 0), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c5), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c2), tracker.parsed.toString());
		}
	}
}
