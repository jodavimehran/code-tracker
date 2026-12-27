package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.codetracker.api.CodeElement;
import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Method;
import org.eclipse.jgit.lib.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.common.graph.EndpointPair;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** The main branch moves a file to another source folder, while the merged branch changes it in the old one: the change belongs to the merged branch. */
public class MergeFromOtherFolderTest {
	private static final String OLD_PATH = "src/p/A.java", NEW_PATH = "src/main/java/p/A.java";
	private static final String BASE = javaClass("class A", "int f;", "int v = 1;", "x();");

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

	private static String javaClass(String declaration, String field, String variable, String inIf) {
		return javaClass(declaration, field, variable, inIf, "a();");
	}

	private static String javaClass(String declaration, String field, String variable, String inIf, String inN) {
		return "package p;\n\n" + declaration + " {\n    " + field + "\n    void m(boolean c) {\n        " + variable + "\n        if (c) {\n            " + inIf
				+ "\n        }\n    }\n    void n() {\n        " + inN + "\n    }\n}\n";
	}

	private void history(String sideVersion) throws Exception {
		history(BASE, sideVersion, NEW_PATH, BASE, sideVersion);
	}

	/** Introduces the class, moves it in the main branch, changes it in the side branch, and merges the side branch. */
	private void history(String baseVersion, String sideVersion, String mainPath, String mainVersion, String mergeVersion) throws Exception {
		base = r.commit(OLD_PATH, baseVersion, "introduce A");
		String mainBranch = r.git.getRepository().getBranch();
		r.git.checkout().setCreateBranch(true).setName("side").call();
		side = r.commit(OLD_PATH, sideVersion, "change A in the side branch");
		r.git.checkout().setName(mainBranch).call();
		main = r.rename(OLD_PATH, mainPath, mainVersion, "move A in the main branch");
		r.git.merge().include(r.git.getRepository().resolve("side")).setCommit(false).call();
		merge = r.rename(OLD_PATH, mainPath, mergeVersion, "merge the side branch");
		assertEquals(2, r.git.log().setMaxCount(1).call().iterator().next().getParentCount());
	}

	private Repository repository() {
		return r.git.getRepository();
	}

	private MethodTrackerImpl method() {
		return new MethodTrackerImpl(repository(), merge, NEW_PATH, "m", 5);
	}

	private VariableTrackerImpl variable() {
		return new VariableTrackerImpl(repository(), merge, NEW_PATH, "m", 5, "v", 6);
	}

	private BlockTrackerImpl block() {
		return new BlockTrackerImpl(repository(), merge, NEW_PATH, "m", 5, CodeElementType.IF_STATEMENT, 7, 9, 7);
	}

	private BlockTrackerImpl statementInIf() {
		return new BlockTrackerImpl(repository(), merge, NEW_PATH, "m", 5, CodeElementType.EXPRESSION_STATEMENT, 8, 8, 8);
	}

	private AttributeTrackerImpl attribute() {
		return new AttributeTrackerImpl(repository(), merge, NEW_PATH, "f", 4);
	}

	private ClassTrackerImpl clazz() {
		return new ClassTrackerImpl(repository(), merge, NEW_PATH, "A", 3);
	}

	/** The types of the changes of each commit. */
	private <T extends CodeElement> Map<String, String> changes(History<T> history) {
		Map<String, String> changes = new TreeMap<>();
		for (History.HistoryInfo<T> info : history.getHistoryInfoList())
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
	public void method_() throws Exception {
		history(javaClass("class A", "int f;", "int v = 1;", "y();"));
		assertEquals(Map.of("side", "body change", "main", "container change", "base", "introduced"), changes(method().track()));
	}

	@Test
	public void blameOfMethod() throws Exception {
		history(BASE.replace("void m(", "int m("));
		assertEquals("side", blamed(method().blame()));
	}

	@Test
	public void block_() throws Exception {
		history(javaClass("class A", "int f;", "int v = 1;", "y();"));
		assertEquals(Map.of("side", "body change", "base", "introduced"), changes(block().track()));
		assertEquals("side", blamed(statementInIf().blame()));
	}

	@Test
	public void variable_() throws Exception {
		history(javaClass("class A", "int f;", "long v = 1;", "x();"));
		assertEquals(Map.of("side", "type change", "base", "introduced"), changes(variable().track()));
	}

	@Test
	public void attribute_() throws Exception {
		history(javaClass("class A", "long f;", "int v = 1;", "x();"));
		assertEquals(Map.of("side", "type change", "main", "container change", "base", "introduced"), changes(attribute().track()));
		assertEquals("side", blamed(attribute().blame()));
	}

	@Test
	public void class_() throws Exception {
		history(javaClass("final class A", "int f;", "int v = 1;", "x();"));
		assertEquals(Map.of("side", "modifier change", "main", "container change", "base", "introduced"), changes(clazz().track()));
		assertEquals("side", blamed(clazz().blame()));
	}

	/** The merge keeps the main branch's change of another method, so that its file differs from both parents. */
	@Test
	public void fileCombinedByTheMerge() throws Exception {
		history(BASE, javaClass("class A", "int f;", "int v = 1;", "y();"), NEW_PATH, javaClass("class A", "int f;", "int v = 1;", "x();", "b();"),
				javaClass("class A", "int f;", "int v = 1;", "y();", "b();"));
		assertEquals(Map.of("side", "body change", "main", "container change", "base", "introduced"), changes(method().track()));
	}

	/** The main branch also changes the method when it moves the file, but the merge does not keep that change. */
	@Test
	public void moveWithAChangeTheMergeDropped() throws Exception {
		history(BASE, javaClass("class A", "int f;", "int v = 1;", "y();"), NEW_PATH, javaClass("class A", "int f;", "int v = 1;", "z();"),
				javaClass("class A", "int f;", "int v = 1;", "y();"));
		assertEquals(Map.of("side", "body change", "main", "container change", "base", "introduced"), changes(method().track()));
	}

	/** An element that the side branch adds was not in the file when the main branch moved it. */
	@Test
	public void addedByTheSideBranch() throws Exception {
		history(javaClass("class A", "", "int v = 1;", "x();"), BASE, NEW_PATH, javaClass("class A", "", "int v = 1;", "x();"), BASE);
		assertEquals(Map.of("side", "introduced"), changes(attribute().track()));
	}

	@Test
	public void changedByTheMerge() throws Exception {
		history(BASE, javaClass("class A", "int f;", "int v = 1;", "y();"), NEW_PATH, BASE, javaClass("class A", "int f;", "int v = 1;", "w();"));
		assertEquals("body change", changes(method().track()).get("merge"));
		assertEquals("body change", changes(block().track()).get("merge"));
	}

	/** Two modules of the merged branch have the class: the file that became the merged one is not known. */
	@Test
	public void twoCandidateFiles() throws Exception {
		String changed = javaClass("class A", "int f;", "int v = 1;", "y();");
		r.commit("other/p/A.java", BASE, "introduce A in another module");
		history(changed);
		assertEquals("body change", changes(method().track()).get("merge"));
		assertEquals("body change", changes(block().track()).get("merge"));
	}

	/** The main branch renames the class and its file: the merge still gets the credit. */
	@Test
	public void renamedFile() throws Exception {
		String renamed = "src/main/java/p/B.java", changed = javaClass("class A", "int f;", "int v = 1;", "y();");
		history(BASE, changed, renamed, BASE.replace("class A", "class B"), changed.replace("class A", "class B"));
		assertEquals("body change", changes(new MethodTrackerImpl(repository(), merge, renamed, "m", 5).track()).get("merge"));
	}

	/** The versions of the method with their lines, and the changes between them. */
	private Set<String> graph(History<Method> history) {
		Set<String> graph = new TreeSet<>();
		for (Method node : history.getGraph().getNodeList())
			graph.add(name(node.getVersion().getId()) + " " + node + " " + node.getLocation().getStartLine() + "-" + node.getLocation().getEndLine());
		for (EndpointPair<Method> edge : history.getGraph().getEdges())
			for (Change change : history.getGraph().getEdgeValue(edge).get().getChangeList())
				graph.add(change.getType().getTitle() + ": " + edge.source() + " -> " + edge.target());
		return graph;
	}

	private History<Method> forward(String startCommitId) throws Exception {
		return new MethodForwardTrackerImpl(repository(), startCommitId, null, OLD_PATH, "m", 5).track();
	}

	@Test
	public void forwardOfMethod() throws Exception {
		history(javaClass("class A", "int f;", "int v = 1;", "y();"));
		assertEquals(Map.of("side", "body change", "main", "container change", "base", "introduced"), changes(forward(base)));
		assertEquals(graph(method().track()), graph(forward(base)));
	}

	/** The main branch merges the same branch twice, and the method changes before each merge. */
	@Test
	public void forwardThroughTwoMerges() throws Exception {
		history(javaClass("class A", "int f;", "int v = 1;", "y();"));
		String mainBranch = r.git.getRepository().getBranch(), last = javaClass("class A", "int f;", "int v = 1;", "z();");
		r.git.checkout().setName("side").call();
		r.commit(OLD_PATH, last, "change A in the side branch again");
		r.git.checkout().setName(mainBranch).call();
		r.git.merge().include(repository().resolve("side")).setCommit(false).call();
		merge = r.rename(OLD_PATH, NEW_PATH, last, "merge the side branch again");
		assertEquals(4, changes(method().track()).size());
		assertEquals(graph(method().track()), graph(forward(base)));
	}

	/** Forward tracking starts in the side branch, whose file never gets to the end commit. */
	@Test
	public void forwardOfMethodAddedByTheSideBranch() throws Exception {
		String withoutMethod = "package p;\n\nclass A {\n    int f;\n    void n() {\n        a();\n    }\n}\n";
		history(withoutMethod, BASE, NEW_PATH, withoutMethod, BASE);
		assertEquals(Map.of("side", "introduced"), changes(forward(side)));
		assertEquals(graph(method().track()), graph(forward(side)));
	}

	@Test
	public void forwardOfMethodRenamedByTheSideBranch() throws Exception {
		history(BASE.replace("void m(", "void k("));
		History<Method> backward = new MethodTrackerImpl(repository(), merge, NEW_PATH, "k", 5).track();
		assertEquals("rename", changes(backward).get("side"));
		assertEquals(graph(backward), graph(forward(base)));
	}

	@Test
	public void forwardOfMethodRemovedAfterTheMerge() throws Exception {
		history(javaClass("class A", "int f;", "int v = 1;", "y();"));
		Map<String, String> expected = changes(method().track());
		String removal = r.commit(NEW_PATH, "package p;\n\nclass A {\n    int f;\n    void n() {\n        a();\n    }\n}\n", "remove m");
		expected.put(removal, "removed");
		assertEquals(expected, changes(forward(base)));
	}
}
