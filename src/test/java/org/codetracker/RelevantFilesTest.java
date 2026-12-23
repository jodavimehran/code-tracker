package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.codetracker.AbstractTracker.CommitModel;
import org.codetracker.element.Class;
import org.junit.jupiter.api.Test;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.UMLModelDiff;

/** The choice of the files that blame compares when it looks for a class in the whole commit. */
public class RelevantFilesTest {
	private static final String BODY = " { int f; void m() { f = f + 1; System.out.println(f); } void n() { m(); m(); } }";

	private final Map<String, String> before = new LinkedHashMap<>();
	private final Map<String, String> current = new LinkedHashMap<>();
	private final Map<String, String> renames = new LinkedHashMap<>();

	@Test
	public void comparesOnlyTheMovedFile() throws Exception {
		moved("src/a/A.java", "package a; class A" + BODY, "src/b/A.java", "package b; class A" + BODY);
		moved("src/a/Other.java", "package a; class Other" + BODY, "src/b/Other.java", "package b; class Other" + BODY);
		UMLModelDiff diff = diff("src/b/A.java");
		assertFiles(diff, set("src/a/A.java"), set("src/b/A.java"));
		assertEquals("b.A", diff.getClassMoveDiffList().get(0).getNextClass().getName());
	}

	@Test
	public void comparesTheFilesThatTheChangedImportsReferTo() throws Exception {
		moved("src/a/A.java", "package a; import x.Used; import x.Same; import static x.Consts.ONE; class A" + BODY,
				"src/b/A.java", "package b; import y.Used; import x.Same; import static y.Consts.ONE; class A" + BODY);
		moved("src/x/Used.java", "package x; public class Used" + BODY, "src/y/Used.java", "package y; public class Used" + BODY);
		moved("src/x/Consts.java", "package x; public class Consts { public static int ONE = 1; }",
				"src/y/Consts.java", "package y; public class Consts { public static int ONE = 1; }");
		before.put("src/x/Same.java", "package x; public class Same { }");
		current.put("src/x/Same.java", "package x; public class Same { int g; }");
		assertFiles(diff("src/b/A.java"), set("src/a/A.java", "src/x/Used.java", "src/x/Consts.java"),
				set("src/b/A.java", "src/y/Used.java", "src/y/Consts.java"));
	}

	@Test
	public void comparesThePackageOfAChangedWildcardImport() throws Exception {
		moved("src/a/A.java", "package a; import x.*; class A" + BODY, "src/b/A.java", "package b; import y.*; class A" + BODY);
		moved("src/x/Used.java", "package x; public class Used" + BODY, "src/y/Used.java", "package y; public class Used" + BODY);
		moved("src/z/Other.java", "package z; class Other" + BODY, "src/w/Other.java", "package w; class Other" + BODY);
		assertFiles(diff("src/b/A.java"), set("src/a/A.java", "src/x/Used.java"), set("src/b/A.java", "src/y/Used.java"));
	}

	/** As commons-lang c6e8f706dc: the folder was renamed in an earlier commit, so the path does not change. */
	@Test
	public void comparesTheSamePathWhenOnlyThePackageIsRenamed() throws Exception {
		before.put("src/b/A.java", "package a; class A" + BODY);
		current.put("src/b/A.java", "package b; class A" + BODY);
		before.put("src/b/Other.java", "package a; class Other" + BODY);
		current.put("src/b/Other.java", "package b; class Other" + BODY);
		assertFiles(diff("src/b/A.java"), set("src/b/A.java"), set("src/b/A.java"));
	}

	@Test
	public void parsesOnlyTheTrackedFileWhenNothingExistedBefore() throws Exception {
		current.put("src/a/A.java", "package a; class A" + BODY);
		current.put("src/a/Other.java", "package a; class Other" + BODY);
		assertFiles(diff("src/a/A.java"), set(), set("src/a/A.java"));
	}

	/** As ant 04744d1c38, which moves two copies of a class: only the comparison of all files can tell which copy is ours. */
	@Test
	public void comparesEverythingWhenAnotherFileHasTheSameName() throws Exception {
		moved("src/a/A.java", "package a; class A" + BODY, "src/b/A.java", "package b; class A" + BODY);
		moved("test/a/A.java", "package a; class A" + BODY, "test/b/A.java", "package b; class A" + BODY);
		assertEverythingIsCompared("src/b/A.java");
	}

	@Test
	public void comparesEverythingWhenTheClassIsRenamed() throws Exception {
		moved("src/a/A.java", "package a; class A" + BODY, "src/a/B.java", "package a; class B" + BODY);
		moved("src/a/Other.java", "package a; class Other" + BODY, "src/b/Other.java", "package b; class Other" + BODY);
		assertEverythingIsCompared("src/a/B.java");
	}

	/** The new member may come from any other file. */
	@Test
	public void comparesEverythingWhenTheClassGainsAMember() throws Exception {
		for (String member : Arrays.asList("void gained() { }", "int gained;", "class Gained { }")) {
			moved("src/a/A.java", "package a; class A" + BODY, "src/b/A.java", "package b; class A" + BODY.replaceFirst("\\{", "{ " + member));
			moved("src/a/Other.java", "package a; class Other" + BODY, "src/b/Other.java", "package b; class Other" + BODY);
			assertEverythingIsCompared("src/b/A.java");
		}
	}

	@Test
	public void comparesEverythingWhenTheFileHasNoEarlierVersion() throws Exception {
		current.put("src/b/A.java", "package b; class A" + BODY);
		before.put("src/a/Other.java", "package a; class Other" + BODY);
		current.put("src/a/Other.java", "package a; class Other { }");
		assertEverythingIsCompared("src/b/A.java");
	}

	private void moved(String pathBefore, String contentBefore, String pathCurrent, String contentCurrent) {
		before.put(pathBefore, contentBefore);
		current.put(pathCurrent, contentCurrent);
		renames.put(pathBefore, pathCurrent);
	}

	private void assertEverythingIsCompared(String path) throws Exception {
		assertFiles(diff(path), before.keySet(), current.keySet());
	}

	private UMLModelDiff diff(String path) throws Exception {
		UMLModel model = GitHistoryRefactoringMinerImpl.createModel(Collections.singletonMap(path, current.get(path)), Collections.emptySet());
		UMLClass umlClass = model.getClassList().get(0);
		CommitModel commitModel = new CommitModel("parent", Collections.emptySet(), before, before, Collections.emptySet(), current, current,
				renames, Collections.emptyList(), 0, 0, "author");
		return RelevantFiles.diff(commitModel, Class.of(umlClass, new VersionImpl("commit", 0, 0, "author")));
	}

	private static void assertFiles(UMLModelDiff diff, Set<String> before, Set<String> current) {
		assertNotNull(diff);
		assertEquals(new TreeSet<>(before), files(diff.getParentModel()));
		assertEquals(new TreeSet<>(current), files(diff.getChildModel()));
	}

	private static Set<String> files(UMLModel model) {
		Set<String> files = new TreeSet<>();
		for (UMLClass umlClass : model.getClassList()) {
			files.add(umlClass.getSourceFile());
		}
		return files;
	}

	private static Set<String> set(String... files) {
		return new TreeSet<>(Arrays.asList(files));
	}
}
