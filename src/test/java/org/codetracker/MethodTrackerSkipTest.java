package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Method;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.UMLModel;

/** Online backward method tracking parses only the commits whose diff touches the method, with the same history. */
public class MethodTrackerSkipTest {
	@TempDir
	Path dir;

	/** Counts the models read, by commit. */
	private static class CountingMethodTracker extends MethodTrackerImpl {
		//backward's step reads the two versions with two threads
		final Map<String, Integer> parsed = new ConcurrentHashMap<>();

		CountingMethodTracker(Repository repository, String startCommitId, String filePath, String methodName, int line) {
			super(repository, startCommitId, filePath, methodName, line);
		}

		@Override
		protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
			parsed.merge(commitId, 1, Integer::sum);
			return super.getUMLModel(commitId, fileNames);
		}
	}

	static class TestRepository implements AutoCloseable {
		final Git git;
		final Path root;
		final List<String> commits = new ArrayList<>();
		private long time = 1_700_000_000_000L;

		TestRepository(Path root) throws Exception {
			this.root = root;
			this.git = Git.init().setDirectory(root.toFile()).call();
		}

		String commit(String path, String content, String message) throws Exception {
			Path file = root.resolve(path);
			Files.createDirectories(file.getParent());
			Files.write(file, content.getBytes(StandardCharsets.UTF_8));
			git.add().addFilepattern(path).call();
			time += 60_000;
			PersonIdent person = new PersonIdent("test", "test@example.com", new Date(time), java.util.TimeZone.getTimeZone("UTC"));
			RevCommit commit = git.commit().setMessage(message).setAuthor(person).setCommitter(person).call();
			commits.add(commit.getName());
			return commit.getName();
		}

		/** Renames the file and writes the new content in one commit. */
		String rename(String path, String newPath, String content, String message) throws Exception {
			git.rm().addFilepattern(path).call();
			return commit(newPath, content, message);
		}

		@Override
		public void close() {
			git.close();
		}
	}

	private static String javaClass(String className, String mAnnotation, String mBody, String nBody, boolean mFirst) {
		String m = (mAnnotation.isEmpty() ? "" : "    " + mAnnotation + "\n") + "    void m() {\n        " + mBody + "\n    }\n";
		String n = "    void n() {\n        " + nBody + "\n    }\n";
		return "package p;\n\npublic class " + className + " {\n" + (mFirst ? m + "\n" + n : n + "\n" + m) + "}\n";
	}

	/** For each commit of the history, its change types. */
	private static Map<String, Set<String>> changes(History<Method> history) {
		Map<String, Set<String>> changes = new LinkedHashMap<>();
		for (History.HistoryInfo<Method> info : history.getHistoryInfoList())
			changes.computeIfAbsent(info.getCommitId(), c -> new TreeSet<>())
					.addAll(info.getChangeList().stream().map(c -> c.getType().getTitle()).collect(Collectors.toList()));
		return changes;
	}

	private static Set<String> set(Change.Type... types) {
		Set<String> set = new TreeSet<>();
		for (Change.Type type : types)
			set.add(type.getTitle());
		return set;
	}

	@Test
	public void javaMethodThroughReorderAnnotationAndClassRename() throws Exception {
		try (TestRepository r = new TestRepository(dir)) {
			String path = "src/p/A.java";
			String c1 = r.commit(path, javaClass("A", "", "a();", "x();", true), "introduce m and n");
			String c2 = r.commit(path, javaClass("A", "", "a();", "y();", true), "change n");
			String c3 = r.commit(path, javaClass("A", "", "b();", "y();", true), "change m");
			String c4 = r.commit(path, javaClass("A", "", "b();", "z();", true), "change n");
			String c5 = r.commit(path, javaClass("A", "", "b();", "w();", true), "change n");
			String c6 = r.commit(path, javaClass("A", "", "b();", "w();", false), "move m after n");
			String c7 = r.commit(path, javaClass("A", "@Deprecated", "b();", "w();", false), "annotate m");
			String c8 = r.commit(path, javaClass("A", "", "b();", "w();", false), "remove the annotation of m");
			String c9 = r.commit(path, javaClass("B", "", "b();", "w();", false), "rename the class");
			String c10 = r.commit(path, javaClass("B", "", "b();", "v();", false), "change n");
			CountingMethodTracker tracker = new CountingMethodTracker(r.git.getRepository(), c10, path, "m", 9);
			History<Method> history = tracker.track();

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c9, set(Change.Type.CONTAINER_CHANGE));
			expected.put(c8, set(Change.Type.ANNOTATION_CHANGE));
			expected.put(c7, set(Change.Type.ANNOTATION_CHANGE));
			expected.put(c3, set(Change.Type.BODY_CHANGE));
			expected.put(c1, set(Change.Type.INTRODUCED));
			assertEquals(expected, changes(history));
			//c5 and c4 change only n: c6's step reads c5 as its parent, but neither is read as the commit of a step
			assertEquals(1, tracker.parsed.getOrDefault(c5, 0), tracker.parsed.toString());
			assertFalse(tracker.parsed.containsKey(c4), tracker.parsed.toString());
		}
	}

	private static String cFile(String totalBody, String otherBody) {
		return "#include <stdio.h>\n\n/* the total */\nint total(int a, int b)\n{\n\t" + totalBody + "\n}\n\nint other(int a)\n{\n\t" + otherBody + "\n}\n";
	}

	@Test
	public void cFunction() throws Exception {
		try (TestRepository r = new TestRepository(dir)) {
			String path = "src/total.c";
			String c1 = r.commit(path, cFile("return a + b;", "return a;"), "introduce total and other");
			String c2 = r.commit(path, cFile("return a + b;", "return a + 1;"), "change other");
			String c3 = r.commit(path, cFile("return a + b;", "return a + 2;"), "change other");
			String c4 = r.commit(path, cFile("return b + a;", "return a + 2;"), "change total");
			String c5 = r.commit(path, cFile("return b + a;", "return a + 3;"), "change other");
			String c6 = r.commit(path, cFile("return b + a;", "return a + 4;"), "change other");
			CountingMethodTracker tracker = new CountingMethodTracker(r.git.getRepository(), c6, path, "total", 4);
			History<Method> history = tracker.track();

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c4, set(Change.Type.BODY_CHANGE));
			expected.put(c1, set(Change.Type.INTRODUCED));
			assertEquals(expected, changes(history));
			assertFalse(tracker.parsed.containsKey(c2), tracker.parsed.toString());
			assertEquals(1, tracker.parsed.getOrDefault(c5, 0), tracker.parsed.toString());
		}
	}
}
