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
import org.codetracker.element.BaseCodeElement;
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

	/** The class A, where the side branch adds an import, comments and annotations, and another method that the main branch may add. */
	private static String annotated(boolean added, String inMain) {
		return "package p;\n\n" + (added ? "import q.B;\n" : "\n") + "\n" + (added ? "/** Class. */\n@X\n" : "\n\n") + "class A {\n" + (added ? "    @X\n" : "\n") + "    int f;\n"
				+ (added ? "    /** Method. */\n    @X\n" : "\n\n") + "    void m() {\n" + (added ? "        //comment\n" : "\n") + "        a();\n    }\n" + inMain + "}\n";
	}

	/** The commit that each import, comment and annotation of the merge is blamed on. */
	private Map<String, String> blameOfAdded() throws Exception {
		Map<String, String> blame = new TreeMap<>();
		blame.put("import", blamed(new ImportTrackerImpl(repository(), merge, NEW_PATH, "p.A", 7, CodeElementType.IMPORT_DECLARATION, 3, 3).blame()));
		blame.put("class javadoc", blamed(comment("p.A", 7, CodeElementType.JAVADOC, 5)));
		blame.put("class annotation", blamed(annotation("p.A", 7, 6).blame()));
		blame.put("field annotation", blamed(annotation("f", 9, 8).blame()));
		blame.put("method javadoc", blamed(comment("m", 12, CodeElementType.JAVADOC, 10)));
		blame.put("method annotation", blamed(annotation("m", 12, 11).blame()));
		blame.put("comment in method", blamed(comment("m", 12, CodeElementType.LINE_COMMENT, 13)));
		return blame;
	}

	private History.HistoryInfo<?> comment(String container, int containerLine, CodeElementType type, int line) throws Exception {
		return new CommentTrackerImpl(repository(), merge, NEW_PATH, container, containerLine, type, line, line).blame();
	}

	private AnnotationTrackerImpl annotation(String container, int containerLine, int line) {
		return new AnnotationTrackerImpl(repository(), merge, NEW_PATH, container, containerLine, CodeElementType.ANNOTATION, line, line);
	}

	private static Map<String, String> blameOfAll(String commit) {
		Map<String, String> blame = new TreeMap<>();
		for (String element : List.of("import", "class javadoc", "class annotation", "field annotation", "method javadoc", "method annotation", "comment in method"))
			blame.put(element, commit);
		return blame;
	}

	@Test
	public void importsCommentsAndAnnotations() throws Exception {
		history(annotated(false, ""), annotated(true, ""), NEW_PATH, annotated(false, ""), annotated(true, ""));
		assertEquals(blameOfAll("side"), blameOfAdded());
		for (AnnotationTrackerImpl annotation : List.of(annotation("p.A", 7, 6), annotation("f", 9, 8), annotation("m", 12, 11)))
			assertEquals(Map.of("side", "introduced"), changes(annotation.track()));
	}

	/** The merged file differs from both parents, but the class, the attribute and the method are the same in the merged branch. */
	@Test
	public void importsCommentsAndAnnotationsOfAFileCombinedByTheMerge() throws Exception {
		String inMain = "    void n() {\n        b();\n    }\n";
		history(annotated(false, ""), annotated(true, ""), NEW_PATH, annotated(false, inMain), annotated(true, inMain));
		assertEquals(blameOfAll("side"), blameOfAdded());
	}

	@Test
	public void commentOfAnAttributeChangedByTheSideBranch() throws Exception {
		String before = "package p;\n\nclass A {\n    int f;\n}\n", after = "package p;\n\nclass A {\n    //comment\n    long f;\n}\n";
		history(before, after, NEW_PATH, before, after);
		assertEquals("side", blamed(comment("f", 5, CodeElementType.LINE_COMMENT, 4)));
	}

	@Test
	public void importsCommentsAndAnnotationsWithTwoCandidateFiles() throws Exception {
		r.commit("other/p/A.java", annotated(false, ""), "introduce A in another module");
		history(annotated(false, ""), annotated(true, ""), NEW_PATH, annotated(false, ""), annotated(true, ""));
		assertEquals(blameOfAll("merge"), blameOfAdded());
	}

	/** A file whose lines start with b (from the base commit), s (added by the side branch), - (removed by it) or m (added by the main branch). */
	private static final String[] FILE = {"bpackage p;", "b", "simport q.B;", "bimport q.C;", "b", "s/** Class. */", "s@X", "bclass A {", "b    int f;", "s    @X", "s    int g;",
			"b    void m() {", "-        a(1);", "s        a(2);", "s        //comment", "b    }", "s    void n() {", "s        b();", "s    }",
			"b    static class B {", "b        int h;", "s        int i;", "b    }", "m    void inMain() {", "m        c();", "m    }", "b}"};

	/** Merges the side branch's version of the file, and checks that its lines are blamed on the given commit. */
	private void assertBlameOfFile(String mainTags, String mergeTags, String blameOfSideBranch) throws Exception {
		history(FileTrackerMergeTest.version(FILE, "b-"), FileTrackerMergeTest.version(FILE, "bs"), NEW_PATH, FileTrackerMergeTest.version(FILE, mainTags), FileTrackerMergeTest.version(FILE, mergeTags));
		FileTrackerImpl tracker = new FileTrackerImpl(repository(), merge, NEW_PATH);
		tracker.blame();
		Map<Character, String> blameOfTag = Map.of('b', "base", 's', blameOfSideBranch, 'm', "main");
		StringBuilder expected = new StringBuilder(), actual = new StringBuilder();
		int lineNumber = 0;
		for (String line : FILE) {
			if (mergeTags.indexOf(line.charAt(0)) < 0)
				continue;
			lineNumber++;
			String text = line.substring(1);
			if (text.isEmpty())
				continue;
			History.HistoryInfo<? extends BaseCodeElement> blame = tracker.getBlameInfo().get(lineNumber);
			expected.append(blameOfTag.get(line.charAt(0))).append(' ').append(text).append('\n');
			actual.append(blame == null ? "?" : name(blame.getCommitId())).append(' ').append(text).append('\n');
		}
		assertEquals(expected.toString(), actual.toString());
	}

	@Test
	public void file() throws Exception {
		assertBlameOfFile("b-", "bs", "side");
	}

	/** The file of the merge is in no parent, so its lines cannot continue in a single one. */
	@Test
	public void blameOfFileCombinedByTheMerge() throws Exception {
		assertBlameOfFile("b-m", "bsm", "merge");
	}

	@Test
	public void fileWithTwoCandidateFiles() throws Exception {
		r.commit("other/p/A.java", FileTrackerMergeTest.version(FILE, "b-"), "introduce A in another module");
		assertBlameOfFile("b-", "bs", "merge");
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
