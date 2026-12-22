package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;

import org.codetracker.api.History;
import org.codetracker.element.Method;
import org.eclipse.jgit.api.MergeCommand;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.merge.MergeStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The forward history of a method that is deleted before the end commit is backward's history from right before the
 * deletion, followed by the removal at the commit that deletes the method.
 */
public class MethodForwardDeletedMethodTest {
	private static final String FILE = "src/a.c";
	@TempDir
	Path dir;

	private static String function(String name, String body) {
		return "int " + name + "(int a)\n{\n\t" + body + "\n}\n";
	}

	private static String file(String... functions) {
		return "#include <stdio.h>\n\n" + String.join("\n", functions);
	}

	/** The nodes of a history with their lines, and its changes. */
	private static Set<String> graph(History<Method> history) {
		Set<String> graph = new TreeSet<>();
		for (Method node : history.getGraph().getNodeList())
			graph.add("NODE " + node + " " + node.getLocation().getStartLine() + "-" + node.getLocation().getEndLine());
		for (History.HistoryInfo<Method> info : history.getHistoryInfoList())
			info.getChangeList().forEach(change -> graph.add("CHANGE " + info.getCommitId() + " " + change.getType().getTitle()));
		return graph;
	}

	/** Forward from f of the start commit to the end equals backward from f of the parent of the deletion, plus the removal. */
	private static void assertRemoved(MethodTrackerSkipTest.TestRepository r, String start, String end, String deletion, String lastPath, int lastLine) throws Exception {
		String parent = r.git.getRepository().resolve(deletion + "^").getName();
		Set<String> forward = graph(new MethodForwardTrackerImpl(r.git.getRepository(), start, end, FILE, "f", 3).track());
		Set<String> expected = graph(new MethodTrackerImpl(r.git.getRepository(), parent, lastPath, "f", lastLine).track());
		Set<String> removal = new TreeSet<>(forward);
		removal.removeAll(expected);
		assertEquals(expected, new TreeSet<>(forward) {{ removeAll(removal); }});
		assertEquals(2, removal.size(), removal.toString());
		assertEquals(Set.of("CHANGE " + deletion + " removed"), new TreeSet<>(removal) {{ removeIf(line -> line.startsWith("NODE ")); }});
	}

	private static String merge(MethodTrackerSkipTest.TestRepository r, MergeStrategy strategy) throws Exception {
		MergeCommand merge = r.git.merge().include(r.git.getRepository().resolve("side")).setMessage("merge side");
		if (strategy != null)
			merge.setStrategy(strategy);
		MergeResult result = merge.call();
		return result.getNewHead().getName();
	}

	@Test
	public void deletedFunction() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "introduce f and g");
			r.commit(FILE, file(function("f", "return a + 1;"), function("g", "return 1;")), "change f");
			r.commit(FILE, file(function("f", "return a + 1;"), function("g", "return 2;")), "change g");
			String deletion = r.commit(FILE, file(function("g", "return 2;")), "delete f");
			String end = r.commit(FILE, file(function("g", "return 3;")), "change g");
			assertRemoved(r, c1, end, deletion, FILE, 3);
			assertRemoved(r, c1, deletion, deletion, FILE, 3);
		}
	}

	@Test
	public void deletedFile() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;")), "introduce f");
			r.commit(FILE, file(function("f", "return a + 1;")), "change f");
			String deletion = r.rename(FILE, "readme.txt", "nothing", "delete the file");
			String end = r.commit("readme.txt", "nothing more", "change another file");
			assertRemoved(r, c1, end, deletion, FILE, 3);
		}
	}

	@Test
	public void movedThenDeletedFunction() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "introduce f and g");
			r.rename(FILE, "src/b.c", file(function("f", "return a;"), function("g", "return 1;"), function("h", "return 5;")), "rename the file");
			r.commit("src/b.c", file(function("f", "return a + 1;"), function("g", "return 1;"), function("h", "return 5;")), "change f");
			String deletion = r.commit("src/b.c", file(function("g", "return 1;"), function("h", "return 5;")), "delete f");
			String end = r.commit("src/b.c", file(function("g", "return 1;"), function("h", "return 6;")), "change h");
			assertRemoved(r, c1, end, deletion, "src/b.c", 3);
		}
	}

	private static final String GAP = "\n/* gap 1 */\n\n/* gap 2 */\n\n/* gap 3 */\n\n";

	@Test
	public void deletionOnASideBranchIsCreditedToItsCommit() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;"), GAP + function("g", "return 1;")), "introduce f and g");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.commit(FILE, file(function("f", "return a;"), GAP + function("g", "return 2;")), "change g on master");
			r.git.checkout().setName("side").call();
			String deletion = r.commit(FILE, file(GAP + function("g", "return 1;")), "delete f on side");
			r.git.checkout().setName(main).call();
			r.commit(FILE, file(function("f", "return a;"), GAP + function("g", "return 3;")), "change g again on master");
			merge(r, null);
			String end = r.commit(FILE, file(GAP + function("g", "return 4;")), "change g");
			assertRemoved(r, c1, end, deletion, FILE, 3);
		}
	}

	@Test
	public void functionDeletedOnASideBranchButKeptByTheMergeIsNotRemoved() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "introduce f and g");
			String main = r.git.getRepository().getBranch();
			r.git.branchCreate().setName("side").call();
			r.git.checkout().setName("side").call();
			r.commit(FILE, file(function("g", "return 2;")), "delete f and change g on side");
			r.git.checkout().setName(main).call();
			String change = r.commit(FILE, file(function("f", "return a + 1;"), function("g", "return 1;")), "change f on master");
			//both sides changed the lines of f: the merge is committed with f of master and g of side
			r.git.merge().include(r.git.getRepository().resolve("side")).setCommit(false).call();
			String end = r.commit(FILE, file(function("f", "return a + 1;"), function("g", "return 2;")), "merge side");
			assertEquals(2, r.git.getRepository().parseCommit(r.git.getRepository().resolve(end)).getParentCount());

			Set<String> backward = graph(new MethodTrackerImpl(r.git.getRepository(), end, FILE, "f", 3).track());
			assertEquals(Set.of("CHANGE " + c1 + " introduced", "CHANGE " + change + " body change"), new TreeSet<>(backward) {{ removeIf(line -> line.startsWith("NODE ")); }});
			assertEquals(backward, graph(new MethodForwardTrackerImpl(r.git.getRepository(), c1, end, FILE, "f", 3).track()));
		}
	}

	@Test
	public void deletedFunctionAddedAgainIsRemovedAtTheDeletion() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "introduce f and g");
			String deletion = r.commit(FILE, file(function("g", "return 1;")), "delete f");
			String again = r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "add f again");
			String end = r.commit(FILE, file(function("f", "return a;"), function("g", "return 2;")), "change g");
			//backward's history of the second f starts where it is added again, so that it is not the history of the first
			Set<String> backward = graph(new MethodTrackerImpl(r.git.getRepository(), end, FILE, "f", 3).track());
			assertEquals(Set.of("CHANGE " + again + " introduced"), new TreeSet<>(backward) {{ removeIf(line -> line.startsWith("NODE ")); }});
			assertRemoved(r, c1, end, deletion, FILE, 3);
		}
	}

	@Test
	public void startAfterTheIntroductionStillFails() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			r.commit(FILE, file(function("f", "return a;"), function("g", "return 1;")), "introduce f and g");
			String c2 = r.commit(FILE, file(function("f", "return a + 1;"), function("g", "return 1;")), "change f");
			String deletion = r.commit(FILE, file(function("g", "return 1;")), "delete f");
			assertThrows(IllegalStateException.class, () -> new MethodForwardTrackerImpl(r.git.getRepository(), c2, deletion, FILE, "f", 3).track());
		}
	}
}
