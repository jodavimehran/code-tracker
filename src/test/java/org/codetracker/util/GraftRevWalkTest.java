package org.codetracker.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.lib.RepositoryCache;
import org.eclipse.jgit.lib.StoredConfig;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** GraftRevWalk applies the grafts of .git/info/grafts, which JGit ignores. */
public class GraftRevWalkTest {
	@TempDir
	Path dir;

	@Test
	public void plainRevWalkIgnoresGrafts() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			try (RevWalk walk = new RevWalk(r.repository)) {
				assertEquals(0, walk.parseCommit(r.b).getParentCount());
			}
		}
	}

	@Test
	public void graftedParentIsUsed() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			try (GraftRevWalk walk = new GraftRevWalk(r.repository)) {
				RevCommit b = walk.parseCommit(r.b);
				assertEquals(1, b.getParentCount());
				assertEquals(r.a, b.getParent(0));
				assertEquals(r.b, walk.parseCommit(r.c).getParent(0));
			}
		}
	}

	@Test
	public void graftsSurviveDispose() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			try (GraftRevWalk walk = new GraftRevWalk(r.repository)) {
				walk.parseCommit(r.b);
				walk.dispose();
				assertEquals(r.a, walk.parseCommit(r.b).getParent(0));
			}
		}
	}

	@Test
	public void noGraftFileBehavesLikeRevWalk() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir);
				GraftRevWalk walk = new GraftRevWalk(r.repository)) {
			assertEquals(0, walk.parseCommit(r.b).getParentCount());
			assertEquals(r.b, walk.parseCommit(r.c).getParent(0));
		}
	}

	@Test
	public void commentsAndBlankLinesAreIgnored() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts("# joins the two histories\n\n" + r.b.getName() + " " + r.a.getName() + "\n\n");
			try (GraftRevWalk walk = new GraftRevWalk(r.repository)) {
				assertEquals(r.a, walk.parseCommit(r.b).getParent(0));
			}
		}
	}

	@Test
	public void graftWithoutParentsMakesARoot() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.c.getName() + "\n");
			try (GraftRevWalk walk = new GraftRevWalk(r.repository)) {
				assertEquals(0, walk.parseCommit(r.c).getParentCount());
			}
		}
	}

	@Test
	public void malformedLineFailsNamingTheFile() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " not-a-commit-id\n");
			IOException e = assertThrows(IOException.class, () -> new GraftRevWalk(r.repository).close());
			assertTrue(e.getMessage().contains("grafts"), e.getMessage());
		}
	}

	@Test
	public void commitGraphIsUsedWithoutGrafts() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			writeCommitGraph(r);
			try (Repository repository = reopen(r); GraftRevWalk walk = new GraftRevWalk(repository)) {
				RevCommit c = walk.parseCommit(r.c);
				assertNotNull(c.getChangedPathFilter(walk));
				assertEquals(r.b, c.getParent(0));
				assertEquals(r.c.getFullMessage(), c.getFullMessage());
				assertEquals(r.c.getAuthorIdent(), c.getAuthorIdent());
				assertEquals(r.c.getCommitTime(), c.getCommitTime());
			}
		}
	}

	@Test
	public void commitGraphIsUsedWithGraftsExceptForTheGraftedCommits() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			writeCommitGraph(r);
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			try (Repository repository = reopen(r); GraftRevWalk walk = new GraftRevWalk(repository)) {
				assertNotNull(walk.parseCommit(r.c).getChangedPathFilter(walk));
				//the commit-graph has the original parents of b
				assertNull(walk.parseCommit(r.b).getChangedPathFilter(walk));
				assertEquals(r.a, walk.parseCommit(r.b).getParent(0));
			}
		}
	}

	@Test
	public void walkOverTheCommitGraphCrossesTheGraft() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			writeCommitGraph(r);
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			try (Repository repository = reopen(r); GraftRevWalk walk = new GraftRevWalk(repository)) {
				walk.markStart(walk.parseCommit(r.c));
				List<ObjectId> commits = new ArrayList<>();
				for (RevCommit commit : walk)
					commits.add(commit.getId());
				assertEquals(List.of(r.c.getId(), r.b.getId(), r.a.getId()), commits);
			}
		}
	}

	@Test
	public void shallowCommitHasNoParentsDespiteTheCommitGraph() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			writeCommitGraph(r);
			Files.write(r.repository.getDirectory().toPath().resolve("shallow"), (r.c.getName() + "\n").getBytes(StandardCharsets.UTF_8));
			try (Repository repository = reopen(r); GraftRevWalk walk = new GraftRevWalk(repository)) {
				assertEquals(0, walk.parseCommit(r.c).getParentCount());
			}
		}
	}

	private static void writeCommitGraph(GraftTestRepository r) throws Exception {
		StoredConfig config = r.repository.getConfig();
		config.setBoolean("core", null, "commitGraph", true);
		config.setBoolean("gc", null, "writeCommitGraph", true);
		config.setBoolean("gc", null, "writeChangedPaths", true);
		config.save();
		r.git.gc().call();
		assertTrue(Files.exists(r.repository.getDirectory().toPath().resolve("objects/info/commit-graph")));
	}

	/** The repository as a new process sees it. */
	private static Repository reopen(GraftTestRepository r) throws IOException {
		return RepositoryCache.FileKey.exact(r.repository.getDirectory(), r.repository.getFS()).open(true);
	}
}
