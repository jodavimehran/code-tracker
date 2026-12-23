package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Annotation;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.UMLModel;

/** Annotation tracking and blame parse only the commits whose diff touches the annotation or its container, with the same result. */
public class AnnotationTrackerSkipTest {
	private static final String PATH = "src/p/A.java";
	private static final String OLD = "@SuppressWarnings(\"old\")";
	private static final String NEW = "@SuppressWarnings(\"new\")";

	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingAnnotationTracker extends AnnotationTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingAnnotationTracker(Repository repository, String startCommitId, String name, int line, int annotationLine) {
			super(repository, startCommitId, PATH, name, line, CodeElementType.ANNOTATION, annotationLine, annotationLine);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String ofClass, String ofAttribute, String ofMethod, String nBody) {
		return "package p;\n\n"                  // 1
				+ ofClass + "\n"                 // 3
				+ "public class A {\n"           // 4
				+ "    " + ofAttribute + "\n"    // 5
				+ "    int limit = 1;\n\n"       // 6
				+ "    " + ofMethod + "\n"       // 8
				+ "    void m() {\n        a();\n    }\n\n" // 9
				+ "    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** Tracks and blames an annotation that the fourth of seven commits changes; the others change only n(). */
	private void assertTrackAndBlame(String name, int line, int annotationLine, String ofClass, String ofAttribute, String ofMethod) throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(PATH, javaClass(OLD, OLD, OLD, "p();"), "introduce A");
			String c2 = r.commit(PATH, javaClass(OLD, OLD, OLD, "q();"), "change n");
			String c3 = r.commit(PATH, javaClass(OLD, OLD, OLD, "r();"), "change n");
			String c4 = r.commit(PATH, javaClass(ofClass, ofAttribute, ofMethod, "r();"), "change the annotation");
			String c5 = r.commit(PATH, javaClass(ofClass, ofAttribute, ofMethod, "s();"), "change n");
			String c6 = r.commit(PATH, javaClass(ofClass, ofAttribute, ofMethod, "t();"), "change n");
			String c7 = r.commit(PATH, javaClass(ofClass, ofAttribute, ofMethod, "u();"), "change n");
			String commits = "of " + r.commits;

			CountingAnnotationTracker tracker = new CountingAnnotationTracker(r.git.getRepository(), c7, name, line, annotationLine);
			History<Annotation> history = tracker.track();
			Map<String, Set<String>> changes = new LinkedHashMap<>();
			for (History.HistoryInfo<Annotation> info : history.getHistoryInfoList())
				changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
						.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c4, Set.of(Change.Type.BODY_CHANGE.getTitle()));
			expected.put(c1, Set.of(Change.Type.INTRODUCED.getTitle()));
			assertEquals(expected, changes);
			assertEquals(7, history.getHistoryReport().getAnalysedCommits());
			//c7 is read as the start and by the first step, with its parent c6; c6, c5, c3 and c2 are skipped
			assertEquals(Map.of(c7, 2, c6, 1, c4, 1, c3, 1, c1, 1), tracker.parsed, commits);

			CountingAnnotationTracker blamer = new CountingAnnotationTracker(r.git.getRepository(), c7, name, line, annotationLine);
			assertEquals(c4, blamer.blame().getCommitId());
			assertEquals(Map.of(c7, 2, c6, 1, c4, 1, c3, 1), blamer.parsed, commits);
		}
	}

	@Test
	public void annotationOfAMethod() throws Exception {
		assertTrackAndBlame("m", 9, 8, OLD, OLD, NEW);
	}

	@Test
	public void annotationOfAnAttribute() throws Exception {
		assertTrackAndBlame("limit", 6, 5, OLD, NEW, OLD);
	}

	@Test
	public void annotationOfAClass() throws Exception {
		assertTrackAndBlame("p.A", 4, 3, NEW, OLD, OLD);
	}

	/** The tracker does not queue the annotation again after a NO CHANGE, as it is not an annotation of m() or run itself. */
	private void assertSkipsInAnonymousClass(String name, int line, int annotationLine, String before, String after) throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			for (int i = 1; i <= 6; i++)
				r.commit(PATH, before + "        n(" + i + ");\n" + after, "commit " + i);
			CountingAnnotationTracker tracker = new CountingAnnotationTracker(r.git.getRepository(), r.commits.get(5), name, line, annotationLine);
			History<Annotation> history = tracker.track();
			assertEquals(1, history.getHistoryInfoList().size());
			assertEquals(r.commits.get(0), history.getHistoryInfoList().get(0).getCommitId());
			assertEquals(6, history.getHistoryReport().getAnalysedCommits());
			//the first step reads the last two commits, and the others are skipped until the first commit
			Map<String, Integer> expected = Map.of(r.commits.get(5), 2, r.commits.get(4), 1, r.commits.get(0), 1);
			assertEquals(expected, tracker.parsed, "of " + r.commits);

			CountingAnnotationTracker blamer = new CountingAnnotationTracker(r.git.getRepository(), r.commits.get(5), name, line, annotationLine);
			assertEquals(r.commits.get(0), blamer.blame().getCommitId());
			assertEquals(expected, blamer.parsed, "of " + r.commits);
		}
	}

	private static final String ANONYMOUS = "new Runnable() {\n            @Override\n            public void run() {\n            }\n        };\n";

	@Test
	public void annotationInAnAnonymousClassOfAMethod() throws Exception {
		assertSkipsInAnonymousClass("m", 4, 6, "package p;\n\npublic class A {\n    void m() {\n        Runnable r = " + ANONYMOUS + "    }\n\n    void k() {\n", "    }\n}\n");
	}

	@Test
	public void annotationInAnAnonymousClassOfAnAttribute() throws Exception {
		assertSkipsInAnonymousClass("run", 4, 5, "package p;\n\npublic class A {\n    Runnable run = " + ANONYMOUS + "\n    void k() {\n", "    }\n}\n");
	}
}
