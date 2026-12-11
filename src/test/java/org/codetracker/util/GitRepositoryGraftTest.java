package org.codetracker.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Parent lookups of GitRepository follow the grafts of .git/info/grafts. */
public class GitRepositoryGraftTest {
	@TempDir
	Path dir;

	@Test
	public void parentIdFollowsTheGraft() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			GitRepository gitRepository = new GitRepository(r.repository);
			assertEquals(r.a.getName(), gitRepository.getParentId(r.b.getName()));
			assertEquals(Collections.singletonList(r.a.getName()), gitRepository.getParentIds(r.b.getName()));
			assertEquals(r.b.getName(), gitRepository.getParentId(r.c.getName()));
		}
	}

	@Test
	public void withoutGraftFileTheNewRootHasNoParent() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			GitRepository gitRepository = new GitRepository(r.repository);
			assertEquals("0", gitRepository.getParentId(r.b.getName()));
			assertEquals(r.b.getName(), gitRepository.getParentId(r.c.getName()));
		}
	}
}
