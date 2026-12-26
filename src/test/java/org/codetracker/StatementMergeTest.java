package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.codetracker.api.CodeElement;
import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** A merge combines changes of both branches in the same method: a statement belongs to the commit of the branch that wrote it. */
public class StatementMergeTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;
	private String base, main, side, merge;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	private static String javaClass(String before, String inIf, String comment) {
		return "package p;\n\npublic class A {\n    void m(boolean c) {\n        " + before + "\n        if (c) {\n            " + inIf
				+ "\n            z();\n        }\n        " + comment + "\n        b();\n    }\n}\n";
	}

	private void history(String mainVersion, String sideVersion, String mergeVersion) throws Exception {
		history(javaClass("a();", "x();", "//old text"), mainVersion, sideVersion, mergeVersion);
	}

	/** Introduces the method, changes it in the main and in the side branch, and merges the side branch. */
	private void history(String baseVersion, String mainVersion, String sideVersion, String mergeVersion) throws Exception {
		base = r.commit(PATH, baseVersion, "introduce m");
		String mainBranch = r.git.getRepository().getBranch();
		r.git.checkout().setCreateBranch(true).setName("side").call();
		side = r.commit(PATH, sideVersion, "change m in the side branch");
		r.git.checkout().setName(mainBranch).call();
		main = r.commit(PATH, mainVersion, "change m in the main branch");
		r.git.merge().include(r.git.getRepository().resolve("side")).setCommit(false).call();
		merge = r.commit(PATH, mergeVersion, "merge the side branch");
		assertEquals(2, r.git.log().setMaxCount(1).call().iterator().next().getParentCount());
	}

	/** The blame of the first statement in the body of the if statement. */
	private String blameInIf() throws Exception {
		return blamed(new BlockTrackerImpl(r.git.getRepository(), merge, PATH, "m", 4, CodeElementType.EXPRESSION_STATEMENT, 7, 7, 7).blame());
	}

	private Map<String, String> ifChanges() throws Exception {
		return changes(CodeElementType.IF_STATEMENT, 6, 9);
	}

	/** The commit and the types of each change of the statement. */
	private Map<String, String> changes(CodeElementType type, int startLine, int endLine) throws Exception {
		return changes(new BlockTrackerImpl(r.git.getRepository(), merge, PATH, "m", 4, type, startLine, endLine, startLine).track().getHistoryInfoList());
	}

	private <T extends CodeElement> Map<String, String> changes(List<History.HistoryInfo<T>> history) {
		Map<String, String> changes = new LinkedHashMap<>();
		for (History.HistoryInfo<T> info : history)
			for (Change change : info.getChangeList())
				changes.merge(name(info.getCommitId()), change.getType().getTitle(), (a, b) -> a + ", " + b);
		return changes;
	}

	private String name(String commitId) {
		return commitId.equals(base) ? "base" : commitId.equals(main) ? "main" : commitId.equals(side) ? "side" : commitId.equals(merge) ? "merge" : commitId;
	}

	private String blamed(History.HistoryInfo<?> blame) {
		assertNotNull(blame);
		return name(blame.getCommitId());
	}

	@Test
	public void blockOfTheSideBranch() throws Exception {
		history(javaClass("a2();", "x();", "//old text"), javaClass("a();", "y();", "//old text"), javaClass("a2();", "y();", "//old text"));
		assertEquals(Map.of("side", "body change", "base", "introduced"), ifChanges());
		assertEquals("side", blameInIf());
	}

	@Test
	public void blockOfTheMainBranch() throws Exception {
		history(javaClass("a();", "y();", "//old text"), javaClass("a2();", "x();", "//old text"), javaClass("a2();", "y();", "//old text"));
		assertEquals(Map.of("main", "body change", "base", "introduced"), ifChanges());
		assertEquals("main", blameInIf());
	}

	@Test
	public void blockChangedByTheMerge() throws Exception {
		history(javaClass("a2();", "x();", "//old text"), javaClass("a();", "y();", "//old text"), javaClass("a2();", "w();", "//old text"));
		assertEquals("body change", ifChanges().get("merge"));
		assertEquals("merge", blameInIf());
	}

	/** The side branch changes the body of a try statement and the main branch its catch clause, so that only the merge has both. */
	@Test
	public void tryStatementCombinedByTheMerge() throws Exception {
		String sideTry = "try { y(); } catch (Exception e) { log(e); }", mainTry = "try { x(); } catch (Exception e) { fail(e); }";
		history(javaClass("a2();", mainTry, "//old text"), javaClass("a();", sideTry, "//old text"), javaClass("a2();", "try { y(); } catch (Exception e) { fail(e); }", "//old text"));
		assertEquals("body change", changes(CodeElementType.TRY_STATEMENT, 7, 7).get("merge"));
	}

	@Test
	public void commentOfTheSideBranch() throws Exception {
		history(javaClass("a2();", "x();", "//old text"), javaClass("a();", "x();", "//new text"), javaClass("a2();", "x();", "//new text"));
		assertEquals("side", blamed(commentBlame()));
	}

	@Test
	public void commentOfTheMainBranch() throws Exception {
		history(javaClass("a();", "x();", "//new text"), javaClass("a2();", "x();", "//old text"), javaClass("a2();", "x();", "//new text"));
		assertEquals("main", blamed(commentBlame()));
	}

	@Test
	public void commentChangedByTheMerge() throws Exception {
		history(javaClass("a2();", "x();", "//old text"), javaClass("a();", "x();", "//new text"), javaClass("a2();", "x();", "//other text"));
		assertEquals("merge", blamed(commentBlame()));
	}

	private History.HistoryInfo<?> commentBlame() throws Exception {
		return new CommentTrackerImpl(r.git.getRepository(), merge, PATH, "m", 4, CodeElementType.LINE_COMMENT, 10, 10).blame();
	}

	private Map<String, String> variableChanges() throws Exception {
		return changes(new VariableTrackerImpl(r.git.getRepository(), merge, PATH, "m", 4, "v", 5).track().getHistoryInfoList());
	}

	@Test
	public void variableOfTheSideBranch() throws Exception {
		history(javaClass("int v = 1;", "x();", ""), javaClass("int v = 1;", "x2();", ""), javaClass("long v = 1;", "x();", ""), javaClass("long v = 1;", "x2();", ""));
		assertEquals(Map.of("side", "type change", "base", "introduced"), variableChanges());
	}

	/** The history of a variable does not include changes of its value. */
	@Test
	public void variableOfTheSideBranchWithAnotherValueInTheMerge() throws Exception {
		history(javaClass("int v = 1;", "x();", ""), javaClass("int v = 1;", "x2();", ""), javaClass("long v = 1;", "x();", ""), javaClass("long v = 2;", "x2();", ""));
		assertEquals(Map.of("side", "type change", "base", "introduced"), variableChanges());
	}

	@Test
	public void variableOfTheMainBranch() throws Exception {
		history(javaClass("int v = 1;", "x();", ""), javaClass("long v = 1;", "x();", ""), javaClass("int v = 1;", "x2();", ""), javaClass("long v = 1;", "x2();", ""));
		assertEquals(Map.of("main", "type change", "base", "introduced"), variableChanges());
	}

	@Test
	public void variableChangedByTheMerge() throws Exception {
		history(javaClass("int v = 1;", "x();", ""), javaClass("int v = 1;", "x2();", ""), javaClass("long v = 1;", "x();", ""), javaClass("double v = 1;", "x2();", ""));
		assertEquals("type change", variableChanges().get("merge"));
	}

	private static String annotated(String annotation, String inIf) {
		return javaClass("a();", inIf, "").replace("void m(", annotation + " void m(");
	}

	private AnnotationTrackerImpl annotationTracker() {
		return new AnnotationTrackerImpl(r.git.getRepository(), merge, PATH, "m", 4, CodeElementType.ANNOTATION, 4, 4);
	}

	private Map<String, String> annotationChanges() throws Exception {
		return changes(annotationTracker().track().getHistoryInfoList());
	}

	@Test
	public void annotationOfTheSideBranch() throws Exception {
		history(annotated("@X(1)", "x();"), annotated("@X(1)", "x2();"), annotated("@X(2)", "x();"), annotated("@X(2)", "x2();"));
		assertEquals(Map.of("side", "body change", "base", "introduced"), annotationChanges());
		assertEquals("side", blamed(annotationTracker().blame()));
	}

	@Test
	public void annotationOfTheMainBranch() throws Exception {
		history(annotated("@X(1)", "x();"), annotated("@X(2)", "x();"), annotated("@X(1)", "x2();"), annotated("@X(2)", "x2();"));
		assertEquals(Map.of("main", "body change", "base", "introduced"), annotationChanges());
		assertEquals("main", blamed(annotationTracker().blame()));
	}

	@Test
	public void annotationChangedByTheMerge() throws Exception {
		history(annotated("@X(1)", "x();"), annotated("@X(1)", "x2();"), annotated("@X(2)", "x();"), annotated("@X(3)", "x2();"));
		assertEquals("body change", annotationChanges().get("merge"));
		assertEquals("merge", blamed(annotationTracker().blame()));
	}
}
