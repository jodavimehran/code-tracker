package org.codetracker.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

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
}
