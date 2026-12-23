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
import org.codetracker.element.Attribute;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.UMLModel;

/** Online attribute tracking parses only the commits whose diff touches the attribute, with the same history. */
public class AttributeTrackerSkipTest {
	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingAttributeTracker extends AttributeTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingAttributeTracker(Repository repository, String startCommitId, String filePath, String attributeName, int attributeLine) {
			super(repository, startCommitId, filePath, attributeName, attributeLine);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String limit, String nBody) {
		return "package p;\n\npublic class A {\n    " + limit + "\n\n    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** For each commit of the history, its change types. */
	private static Map<String, Set<String>> changes(History<Attribute> history) {
		Map<String, Set<String>> changes = new LinkedHashMap<>();
		for (History.HistoryInfo<Attribute> info : history.getHistoryInfoList())
			changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
					.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
		return changes;
	}

	@Test
	public void attributeOfAJavaClass() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass("int limit = 1;", "p();"), "introduce limit and n");
			String c2 = r.commit(path, javaClass("int limit = 1;", "q();"), "change n");
			String c3 = r.commit(path, javaClass("int limit = 1;", "r();"), "change n");
			String c4 = r.commit(path, javaClass("int limit = 2;", "r();"), "change the initializer");
			String c5 = r.commit(path, javaClass("int limit = 2;", "s();"), "change n");
			String c6 = r.commit(path, javaClass("int limit = 2;", "t();"), "change n");
			String c7 = r.commit(path, javaClass("long limit = 2;", "t();"), "change the type");
			String c8 = r.commit(path, javaClass("long limit = 2;", "u();"), "change n");
			CountingAttributeTracker tracker = new CountingAttributeTracker(r.git.getRepository(), c8, path, "limit", 4);
			History<Attribute> history = tracker.track();

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c7, Set.of(Change.Type.TYPE_CHANGE.getTitle()));
			expected.put(c4, Set.of(Change.Type.INITIALIZER_CHANGE.getTitle()));
			expected.put(c1, Set.of(Change.Type.INTRODUCED.getTitle()));
			assertEquals(expected, changes(history));
			assertEquals(8, history.getHistoryReport().getAnalysedCommits());
			//c7 and c4 touch the attribute, so that c6 and c3 are read once, as their parents
			assertEquals(1, tracker.parsed.getOrDefault(c6, 0), tracker.parsed.toString());
			assertEquals(1, tracker.parsed.getOrDefault(c3, 0), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c5), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c2), tracker.parsed.toString());
		}
	}
}
