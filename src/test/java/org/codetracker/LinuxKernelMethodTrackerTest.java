package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Method;
import org.codetracker.experiment.oracle.history.MethodHistoryInfo;
import org.codetracker.util.GraftRevWalk;
import org.codetracker.util.MethodForwardOracleTest;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.refactoringminer.util.GitServiceImpl;

/**
 * Tracks 12 functions of the Linux kernel backward, and then forward from the commit that introduces them. Both
 * directions must give the same history. When a function has several definitions in the end commit (under #ifdef), forward
 * follows all of them, and only the branch of the function tracked backward is compared.
 * <p>
 * CodeTracker ends the history of a function extracted from another one at the extraction, and keeps an evolution hook to the
 * source function. The test follows the hooks: it also tracks the source function in both directions, from the parent of the
 * extraction. The last three columns have the name, introducing commit and number of commits with changes of the source
 * function; they are empty for a function without a hook.
 * <p>
 * It runs only locally, because it needs a complete clone of the kernel whose .git/info/grafts joins the history before
 * 2005, and which has a commit-graph with changed-path filters ("Large repositories" in README.md). The clone is
 * tmp/torvalds/linux, or the folder given with -Dlinux.repository. Without a clone the test is skipped; a clone without
 * the grafts or the commit-graph fails.
 * <p>
 * The expected introducing commits and numbers of changes were recorded from CodeTracker, not validated manually.
 */
@DisabledIfEnvironmentVariable(named = "CI", matches = "true")
@Execution(ExecutionMode.SAME_THREAD)
public class LinuxKernelMethodTrackerTest {
	private static final File CLONE = new File(System.getProperty("linux.repository", System.getProperty("user.dir") + "/tmp/torvalds/linux"));
	/** Checks the grafts of the clone: Linux-2.6.12-rc2, the first commit of the kernel's git repository, has a parent only through them. */
	private static final String GRAFTED_COMMIT = "1da177e4c3f41524e886b7f1b8a0c1fc7321cac2";
	/** Checks the commit-graph of the clone: any commit that is in it has a changed-path filter. */
	private static final String COMMIT_IN_COMMIT_GRAPH = "262ef8e55b7ccd435619c1946249131d0f5b72db";
	private static Repository repository;

	@BeforeAll
	public static void openClone() throws Exception {
		if (!CLONE.isDirectory())
			return;
		repository = new GitServiceImpl().openRepository(CLONE.getPath());
		try (GraftRevWalk walk = new GraftRevWalk(repository)) {
			assertTrue(walk.parseCommit(ObjectId.fromString(GRAFTED_COMMIT)).getParentCount() > 0,
					CLONE + " has no .git/info/grafts that joins the history before 2005");
			RevCommit commit = walk.parseCommit(ObjectId.fromString(COMMIT_IN_COMMIT_GRAPH));
			assertNotNull(commit.getChangedPathFilter(walk),
					CLONE + " has no commit-graph with changed-path filters, see \"Large repositories\" in README.md");
		}
	}

	@AfterAll
	public static void closeClone() {
		if (repository != null)
			repository.close();
	}

	@ParameterizedTest(name = "{2}")
	@CsvSource({
		"kernel/fork.c, 262ef8e55b7ccd435619c1946249131d0f5b72db, alloc_thread_stack_node, 329, b69c49b78457f681ecfb3147bd968434ee6559c1, 34,,,",
		"kernel/audit.c, f26d04331360d42dbd6b58448bd98e4edbfbe1c5, kauditd_retry_skb, 616, c6480207fdf7b61de216ee23e93eac0a6878fa74, 2,,,",
		"kernel/sched/core.c, 04e49d926f438134b6453505aa206e70f8cf4cb1, raw_spin_rq_lock_nested, 636, 39d371b7c0c299d489041884d005aacc4bba8c15, 4,,,",
		"kernel/dma/mapping.c, ed7fc3cbb38ffdca7a189e15982ce96acab4684c, dma_unmap_phys, 216, f7326196a781622b33bfbdabb00f5e72b5fb5679, 2, dma_unmap_page_attrs, d3fa60d7bfdc9a0ff1a524bdef96b3db1fd62022, 11",
		"kernel/power/hibernate.c, 23f62d7ab25bd1a7dbbb89cfcd429df7735855af, resume_target_kernel, 455, c654a54849a3c0000f1f0c28cb207ddfe2fd07e0, 36,,,",
		"kernel/sched/clock.c, 0f613bfa8268a89be25f2b6b58fc6fe8ccd9a2ba, sched_clock_local, 263, b04a0f4c1651a553ee1a03dc70297d66ec74db5c, 28, __rq_clock, 20d315d42aed95423a7203e1d7e84086004b5a00, 1",
		"kernel/trace/trace_sched_switch.c, 2cc621fd2e9b8494df06de459c14738cf76add91, tracing_saved_tgids_open, 499, 99c621d704cf1c4eb74c3c42e674edf3df64f92d, 3,,,",
		"kernel/unwind/deferred.c, 639214f65b1db87c6992eadf93079ff0d8768c2d, unwind_deferred_cancel, 299, 2dffa355f6c279e7d2e574abf9446c41a631c9e5, 5,,,",
		"kernel/rcu/srcutree.c, 56eb8be144c2bdb3a96a0d4365777fc64c65c5d4, srcu_readers_active, 575, dad81a2026841b5e2651aab58a7398c13cc05847, 6,,,",
		"kernel/printk/printk.c, bee43904dc774b35bb159693ff3f3ff222590bb1, devkmsg_write, 723, 7e5b58bcbcb3d7518389c1d82fb6e926f5a9f72c, 15,,,",
		"kernel/module/main.c, d593e0cabdf6428560f311af0657642979b2c8ad, symbol_put_addr, 816, aa65be3f456be1ac4359f7fffeb7b4ae3c149419, 8,,,",
		"kernel/fork.c, 9fd99788f3e5a129908c242bb29946077ca46611, copy_process, 1967, 9fb720106e1e94ded2fb229512c0349a1aba7b51, 410, do_fork, 9417d4148f0ddc5ee2cc1114ce97c71c5e4cb4b7, 140"
	})
	public void forwardEqualsBackward(String file, String commit, String function, int line, String introducedIn, int changes,
			String sourceFunction, String sourceIntroducedIn, Integer sourceChanges) throws Exception {
		assumeTrue(repository != null, "There is no clone of the Linux kernel in " + CLONE);
		Optional<Method> source = track(file, commit, function, line, introducedIn, changes);
		assertEquals(sourceFunction, source.map(method -> method.getUmlOperation().getName()).orElse(null), "function that " + function + " was extracted from");
		if (source.isPresent()) {
			Method method = source.get();
			Optional<Method> next = track(method.getFilePath(), method.getVersion().getId(), sourceFunction, method.getLocation().getStartLine(), sourceIntroducedIn, sourceChanges);
			assertFalse(next.isPresent(), sourceFunction + " was extracted from another function too, which the test does not track: " + next);
		}
	}

	/**
	 * Tracks a function backward, and then forward from the commit that introduces it. Checks that both histories are the same,
	 * and have the expected introducing commit and number of commits with changes.
	 *
	 * @return the function it was extracted from, in the parent of the introducing commit, if its introduction has an evolution hook
	 */
	private static Optional<Method> track(String file, String commit, String function, int line, String introducedIn, int changes) throws Exception {
		long start = System.nanoTime();
		History<Method> backward = CodeTracker.methodTracker().repository(repository).filePath(file).startCommitId(commit)
				.methodName(function).methodDeclarationLineNumber(line).build().track();
		long middle = System.nanoTime();

		List<History.HistoryInfo<Method>> introductions = backward.getHistoryInfoList().stream()
				.filter(info -> info.getChangeList().stream().anyMatch(change -> change.getType() == Change.Type.INTRODUCED))
				.collect(Collectors.toList());
		assertEquals(1, introductions.size(), function);
		Method introduced = introductions.get(0).getElementAfter();
		String introducingCommit = introductions.get(0).getCommitId();

		long forwardStart = System.nanoTime();
		History<Method> forward = CodeTracker.methodTracker().repository(repository).filePath(introduced.getFilePath())
				.startCommitId(introducingCommit).endCommitId(commit).methodName(introduced.getUmlOperation().getName())
				.methodDeclarationLineNumber(introduced.getLocation().getStartLine()).buildForward().track();
		System.out.printf("%s: backward %.1f s, forward %.1f s%n", function, (middle - start) / 1e9, (System.nanoTime() - forwardStart) / 1e9);

		MethodHistoryInfo end = new MethodHistoryInfo();
		end.setFilePath(file);
		end.setStartCommitId(commit);
		end.setFunctionName(function);
		end.setFunctionStartLine(line);
		assertEquals(graph(backward), graph(MethodForwardOracleTest.branch(forward, end)));
		assertEquals(introducedIn, introducingCommit, "commit that introduces " + function);
		assertEquals(changes, backward.getHistoryInfoList().size(), "commits with changes of " + function);
		return introductions.get(0).getChangeList().stream().filter(change -> change.getEvolutionHook().isPresent())
				.map(change -> (Method) change.getEvolutionHook().get().getElementBefore()).findFirst();
	}

	/** The nodes of a history with their lines, and its edges with their changes, which have no fixed order. */
	private static Set<String> graph(History<Method> history) {
		Set<String> graph = new TreeSet<>();
		for (Method node : history.getGraph().getNodeList())
			graph.add("NODE " + node + " " + node.getLocation().getStartLine() + "-" + node.getLocation().getEndLine());
		history.getGraph().getEdges().forEach(edge -> graph.add("EDGE " + edge.source() + " -> " + edge.target() + " : "
				+ history.getGraph().getEdgeValue(edge).get().getChangeList().stream().map(Object::toString).sorted().collect(Collectors.toList())));
		return graph;
	}
}
