package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Method;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Forward method tracking follows a method into its file renamed in the same folder with only comments changed (linux
 * 8b759b84, kernel/power/disk.c to hibernate.c), which RefactoringMiner reports as a renamed module, and gives the same
 * changes as backward tracking.
 */
public class MethodForwardRenamedFileTest {
	@TempDir
	Path dir;

	private static String cFile(String comment, String totalBody) {
		return "/*\n * " + comment + "\n */\n#include <stdio.h>\n\nint total(int a, int b)\n{\n\t" + totalBody + "\n}\n\nint other(int a)\n{\n\treturn a;\n}\n";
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
	public void cFunctionThroughSameFolderFileRename() throws Exception {
		try (MethodTrackerSkipTest.TestRepository r = new MethodTrackerSkipTest.TestRepository(dir)) {
			String c1 = r.commit("src/disk.c", cFile("src/disk.c - total support.", "return a + b;"), "introduce total");
			String c2 = r.rename("src/disk.c", "src/hibernate.c", cFile("src/hibernate.c - total support.", "return a + b;"), "rename disk.c to hibernate.c");
			String c3 = r.commit("src/hibernate.c", cFile("src/hibernate.c - total support.", "return b + a;"), "change total");

			Map<String, Set<String>> expected = new LinkedHashMap<>();
			expected.put(c3, set(Change.Type.BODY_CHANGE));
			expected.put(c2, set(Change.Type.CONTAINER_CHANGE));
			expected.put(c1, set(Change.Type.INTRODUCED));
			Map<String, Set<String>> backward = changes(new MethodTrackerImpl(r.git.getRepository(), c3, "src/hibernate.c", "total", 6).track());
			assertEquals(expected, backward);
			Map<String, Set<String>> forward = changes(new MethodForwardTrackerImpl(r.git.getRepository(), c1, c3, "src/disk.c", "total", 6).track());
			assertEquals(backward, forward);
		}
	}
}
