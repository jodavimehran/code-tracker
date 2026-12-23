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
import org.codetracker.element.Variable;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.UMLModel;

/** Online variable tracking parses only the commits whose diff touches the method of the variable, with the same history. */
public class VariableTrackerSkipTest {
	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingVariableTracker extends VariableTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingVariableTracker(Repository repository, String startCommitId, String filePath, String methodName, int methodLine, String variableName, int line) {
			super(repository, startCommitId, filePath, methodName, methodLine, variableName, line);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String type, String call, String nBody) {
		return "package p;\n\npublic class A {\n    void m() {\n        " + type + " v = f();\n        g(v);\n        " + call + "\n    }\n\n    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** For each commit of the history, its change types. */
	private static Map<String, Set<String>> changes(History<Variable> history) {
		Map<String, Set<String>> changes = new LinkedHashMap<>();
		for (History.HistoryInfo<Variable> info : history.getHistoryInfoList())
			changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
					.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
		return changes;
	}

	@Test
	public void localVariableOfAJavaMethod() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass("int", "x();", "p();"), "introduce m and n");
			String c2 = r.commit(path, javaClass("int", "x();", "q();"), "change n");
			String c3 = r.commit(path, javaClass("int", "x();", "r();"), "change n");
			String c4 = r.commit(path, javaClass("long", "x();", "r();"), "change the type of the variable");
			String c5 = r.commit(path, javaClass("long", "x();", "s();"), "change n");
			String c6 = r.commit(path, javaClass("long", "x();", "t();"), "change n");
			String c7 = r.commit(path, javaClass("long", "y();", "t();"), "change m but not the variable");
			String c8 = r.commit(path, javaClass("long", "y();", "u();"), "change n");
			CountingVariableTracker tracker = new CountingVariableTracker(r.git.getRepository(), c8, path, "m", 4, "v", 5);
			History<Variable> history = tracker.track();

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c4, Set.of(Change.Type.TYPE_CHANGE.getTitle()));
			expected.put(c1, Set.of(Change.Type.INTRODUCED.getTitle()));
			assertEquals(expected, changes(history));
			//c7 and c4 touch m, so that c6 and c3 are read once, as their parents, also after the variable changes in c4
			assertEquals(1, tracker.parsed.getOrDefault(c6, 0), tracker.parsed.toString());
			assertEquals(1, tracker.parsed.getOrDefault(c3, 0), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c5), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c2), tracker.parsed.toString());
		}
	}
}
