package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Class;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.UMLModel;

/** Class tracking and blame parse only the commits whose diff touches the declaration of the class, with the same result. */
public class ClassTrackerSkipTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingClassTracker extends ClassTrackerImpl {
		//a step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingClassTracker(Repository repository, String startCommitId, int line) {
			super(repository, startCommitId, PATH, "A", line);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	private static String javaClass(String declaration, String nBody) {
		return "package p;\n\n" + declaration + " {\n    void n() {\n        " + nBody + "\n    }\n}\n";
	}

	/** Eight commits: the first introduces A, the third changes its superclass, the sixth its visibility, and the others only n(). */
	private static void commit(MethodTrackerSkipTest.TestRepository r) throws Exception {
		r.commit(PATH, javaClass("class A", "a();"), "introduce A");
		r.commit(PATH, javaClass("class A", "b();"), "change n");
		r.commit(PATH, javaClass("class A extends B", "b();"), "change the superclass");
		r.commit(PATH, javaClass("class A extends B", "c();"), "change n");
		r.commit(PATH, javaClass("class A extends B", "d();"), "change n");
		r.commit(PATH, javaClass("public class A extends B", "d();"), "change the visibility");
		r.commit(PATH, javaClass("public class A extends B", "e();"), "change n");
		r.commit(PATH, javaClass("public class A extends B", "f();"), "change n");
	}

	@Test
	public void trackParsesOnlyTheCommitsThatTouchTheDeclaration() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			commit(r);
			CountingClassTracker tracker = new CountingClassTracker(r.git.getRepository(), r.commits.get(7), 3);
			History<Class> history = tracker.track();

			Map<String, Set<String>> changes = new LinkedHashMap<>();
			for (History.HistoryInfo<Class> info : history.getHistoryInfoList())
				changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
						.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(r.commits.get(5), Set.of(Change.Type.ACCESS_MODIFIER_CHANGE.getTitle()));
			expected.put(r.commits.get(2), Set.of(Change.Type.SUPERCLASS_CHANGE.getTitle()));
			expected.put(r.commits.get(0), Set.of(Change.Type.INTRODUCED.getTitle()));
			assertEquals(expected, changes);
			assertEquals(8, history.getHistoryReport().getAnalysedCommits());
			//the last commit is read as the start and by the first step; a commit that touches the declaration is read with its parent
			assertEquals(Map.of(r.commits.get(7), 2, r.commits.get(6), 1, r.commits.get(5), 1, r.commits.get(4), 1, r.commits.get(2), 1,
					r.commits.get(1), 1, r.commits.get(0), 1), tracker.parsed, "of " + r.commits);
		}
	}

	@Test
	public void blameParsesOnlyTheCommitsThatTouchTheDeclaration() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			commit(r);
			//the closing brace of A is of the commit that introduced it, so that all the changes are passed
			CountingClassTracker brace = new CountingClassTracker(r.git.getRepository(), r.commits.get(7), 7);
			assertEquals(r.commits.get(0), brace.blame().getCommitId());
			assertEquals(Map.of(r.commits.get(7), 2, r.commits.get(6), 1, r.commits.get(5), 1, r.commits.get(4), 1, r.commits.get(2), 1,
					r.commits.get(1), 1, r.commits.get(0), 1), brace.parsed, "of " + r.commits);

			CountingClassTracker declaration = new CountingClassTracker(r.git.getRepository(), r.commits.get(7), 3);
			assertEquals(r.commits.get(5), declaration.blame().getCommitId());
			assertEquals(Map.of(r.commits.get(7), 2, r.commits.get(6), 1, r.commits.get(5), 1, r.commits.get(4), 1), declaration.parsed, "of " + r.commits);
		}
	}

	/** Counts the reads of the files that only the comparison of a whole commit reads. */
	private static class WholeCommitClassTracker extends CountingClassTracker {
		final AtomicInteger comparisons = new AtomicInteger();

		WholeCommitClassTracker(Repository repository, String startCommitId, int line) {
			super(repository, startCommitId, line);
		}

		@Override
		public CommitModel getCommitModel(String commitId) throws Exception {
			CommitModel m = super.getCommitModel(commitId);
			Map<String, String> current = new AbstractMap<String, String>() {
				@Override
				public Set<Entry<String, String>> entrySet() {
					comparisons.incrementAndGet();
					return m.fileContentsCurrentTrimmed.entrySet();
				}
			};
			return new CommitModel(m.parentCommitId, m.repositoryDirectoriesBefore, m.fileContentsBeforeOriginal, m.fileContentsBeforeTrimmed,
					m.repositoryDirectoriesCurrent, m.fileContentsCurrentOriginal, current, m.renamedFilesHint, m.moveSourceFolderRefactorings,
					m.renamedModuleRefactorings, m.commitTime, m.authoredTime, m.commitAuthorName);
		}
	}

	/** Tracks A, which the second commit adds with B, and which changes C, a class of the first commit, if {@code changesC}. */
	private void assertAddedWithOtherFiles(boolean changesC) throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit("src/p/C.java", "package p;\n\nclass C {\n    int c = 1;\n}\n", "introduce C");
			Files.write(dir.resolve("src/p/B.java"), List.of("package p;", "", "class B {", "    int b = 1;", "}"));
			r.git.add().addFilepattern("src/p/B.java").call();
			if (changesC) {
				Files.write(dir.resolve("src/p/C.java"), List.of("package p;", "", "class C {", "    int c = 2;", "}"));
				r.git.add().addFilepattern("src/p/C.java").call();
			}
			String added = r.commit(PATH, javaClass("class A", "a();"), "introduce A and B");
			WholeCommitClassTracker tracker = new WholeCommitClassTracker(r.git.getRepository(), added, 3);
			History<Class> history = tracker.track();

			assertEquals(1, history.getHistoryInfoList().size());
			History.HistoryInfo<Class> info = history.getHistoryInfoList().get(0);
			assertEquals(added, info.getCommitId());
			assertEquals(List.of("new class"), info.getChangeList().stream().map(Object::toString).collect(Collectors.toList()));
			assertEquals(1, history.getHistoryReport().getStep5());
			assertEquals(changesC, tracker.comparisons.get() > 0);
		}
	}

	@Test
	public void classOfACommitThatOnlyAddsFilesIsNewWithoutComparingTheCommit() throws Exception {
		assertAddedWithOtherFiles(false);
	}

	@Test
	public void classOfACommitThatAlsoChangesAFileIsCompared() throws Exception {
		assertAddedWithOtherFiles(true);
	}
}
