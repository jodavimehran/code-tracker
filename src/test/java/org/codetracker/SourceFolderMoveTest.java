package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Annotation;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** The annotations and comments of a class with a nested class are followed when its file moves to another source folder. */
public class SourceFolderMoveTest {
	private static final String OLD_PATH = "src/p/A.java", NEW_PATH = "src/main/java/p/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;
	private String added, moved;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	private static String javaClass(String element, String nestedElement) {
		return "package p;\n\n" + element + "class A {\n    void n() {\n        a();\n    }\n\n" + nestedElement + "    static class Nested {\n        int f;\n    }\n}\n";
	}

	/** Introduces the class, adds the element in line 3 above it, and moves the file. */
	private Repository history(String element, String nestedElement) throws Exception {
		r.commit(OLD_PATH, javaClass("", nestedElement), "introduce A");
		added = r.commit(OLD_PATH, javaClass(element, nestedElement), "add the element");
		moved = r.rename(OLD_PATH, NEW_PATH, javaClass(element, nestedElement), "move the source folder");
		return r.git.getRepository();
	}

	private AnnotationTrackerImpl annotationTracker(String nestedElement) throws Exception {
		return new AnnotationTrackerImpl(history("@Deprecated\n", nestedElement), moved, NEW_PATH, "p.A", 4, CodeElementType.ANNOTATION, 3, 3);
	}

	private void assertBlamesAdded(History.HistoryInfo<?> blame) {
		assertNotNull(blame, "no blame, commits " + r.commits);
		assertEquals(added, blame.getCommitId(), "of " + r.commits);
	}

	@Test
	public void blameOfAnnotation() throws Exception {
		assertBlamesAdded(annotationTracker("").blame());
	}

	@Test
	public void blameOfAnnotationThatTheNestedClassAlsoHas() throws Exception {
		assertBlamesAdded(annotationTracker("    @Deprecated\n").blame());
	}

	@Test
	public void historyOfAnnotation() throws Exception {
		List<String> introduced = new ArrayList<>();
		for (History.HistoryInfo<Annotation> info : annotationTracker("").track().getHistoryInfoList())
			for (Change change : info.getChangeList())
				if (change.getType() == Change.Type.INTRODUCED)
					introduced.add(info.getCommitId());
		assertEquals(List.of(added), introduced, "of " + r.commits);
	}

	@Test
	public void blameOfJavadoc() throws Exception {
		assertBlamesAdded(new CommentTrackerImpl(history("/** Text of A. */\n", ""), moved, NEW_PATH, "p.A", 4, CodeElementType.JAVADOC, 3, 3).blame());
	}

	@Test
	public void blameOfLineComment() throws Exception {
		assertBlamesAdded(new CommentTrackerImpl(history("//text of A\n", ""), moved, NEW_PATH, "p.A", 4, CodeElementType.LINE_COMMENT, 3, 3).blame());
	}

	/** RefactoringMiner matches the local class of a method with the one of another method. */
	@Test
	public void blameOfMethodsInLocalClassesWithTheSameName() throws Exception {
		String getter = "            public String getFoo() { return null; }\n", setter = "            public C setFoo(String foo) { return this; }\n";
		String source = "package p;\n\nclass A {\n" + methodWithLocalClass("getterOnly", getter) + methodWithLocalClass("setterOnly", setter) + methodWithLocalClass("both", getter + setter) +
				methodWithLocalClass("overloaded", getter + setter + "            public C setFoo(Number foo) { return this; }\n") + "}\n";
		String introduced = r.commit(OLD_PATH, source, "introduce A");
		moved = r.rename(OLD_PATH, NEW_PATH, source, "move the source folder");
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), moved, NEW_PATH);
		tracker.blame();
		String[] lines = source.split("\n");
		for (int line = 1; line <= lines.length; line++) {
			if (!lines[line - 1].isEmpty()) {
				History.HistoryInfo<?> blame = tracker.getBlameInfo().get(line);
				assertNotNull(blame, "no blame of line " + line + ": " + lines[line - 1]);
				assertEquals(introduced, blame.getCommitId(), "line " + line + ": " + lines[line - 1]);
			}
		}
	}

	private static String methodWithLocalClass(String name, String methods) {
		return "    void " + name + "() {\n        class C {\n" + methods + "        }\n        check(C.class);\n    }\n\n";
	}
}
