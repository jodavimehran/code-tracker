package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.change.Change;
import org.codetracker.element.Method;
import org.codetracker.util.GraftTestRepository;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.MergeResult;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tracking across the grafts of .git/info/grafts, and equivalence of the commit walk of getCommits with git log. */
public class BaseTrackerGraftTest {
	@TempDir
	Path dir;

	@Test
	public void commitsFollowTheGraftLikeGitLog() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			List<String> commits = BaseTracker.getCommits(r.repository, r.c.getName(), GraftTestRepository.FILE, r.git);
			assertEquals(Arrays.asList(r.c.getName(), r.a.getName()), commits);
			assertEquals(gitLog(dir, r.c.getName(), GraftTestRepository.FILE), commits);
		}
	}

	@Test
	public void methodHistoryCrossesTheGraft() throws Exception {
		try (GraftTestRepository r = new GraftTestRepository(dir)) {
			r.writeGrafts(r.b.getName() + " " + r.a.getName() + "\n");
			History<Method> history = CodeTracker.methodTracker().repository(r.repository).filePath(GraftTestRepository.FILE)
					.startCommitId(r.c.getName()).methodName("foo").methodDeclarationLineNumber(2).build().track();
			List<String> introduced = new ArrayList<>();
			List<String> commits = new ArrayList<>();
			for (History.HistoryInfo<Method> info : history.getHistoryInfoList()) {
				commits.add(info.getCommitId());
				for (Change change : info.getChangeList())
					if (change.getType() == Change.Type.INTRODUCED)
						introduced.add(info.getCommitId());
			}
			assertEquals(Arrays.asList(r.a.getName()), introduced, "introduced in " + introduced + ", history " + commits);
			assertTrue(commits.contains(r.c.getName()), "history " + commits);
			assertTrue(!commits.contains(r.b.getName()), "history " + commits);
		}
	}

	@Test
	public void sameCommitsAsLogCommandWithMerges() throws Exception {
		try (Git git = Git.init().setDirectory(dir.toFile()).setInitialBranch("main").call()) {
			write("f.txt", "1"); write("g.txt", "1");
			commit(git, "base", 1);
			git.branchCreate().setName("side").call();
			write("f.txt", "2"); commit(git, "main changes f", 2);
			git.checkout().setName("side").call();
			write("g.txt", "2"); commit(git, "side changes g", 3);
			write("f.txt", "3"); commit(git, "side changes f", 4);
			git.checkout().setName("main").call();
			MergeResult merge = git.merge().include(git.getRepository().resolve("side")).setCommit(false).call();
			write("f.txt", "4");
			commit(git, "merge, resolving f " + merge.getMergeStatus(), 5);
			git.branchCreate().setName("side2").call();
			write("g.txt", "3"); commit(git, "main changes g", 6);
			git.checkout().setName("side2").call();
			write("h.txt", "1"); commit(git, "side2 adds h", 7);
			git.checkout().setName("main").call();
			git.merge().include(git.getRepository().resolve("side2")).setMessage("merge side2").call();
			String head = git.getRepository().resolve("HEAD").getName();
			for (String path : Arrays.asList("f.txt", "g.txt", "h.txt", "missing.txt"))
				assertEquals(logCommand(git.getRepository(), head, path), BaseTracker.getCommits(git.getRepository(), head, path, git), path);
		}
	}

	@Test
	public void sameCommitsAsLogCommandOnThisProject() throws Exception {
		FileRepositoryBuilder builder = new FileRepositoryBuilder().findGitDir(new File(System.getProperty("user.dir")));
		assertTrue(builder.getGitDir() != null, "no git repository at " + System.getProperty("user.dir"));
		try (Repository repository = builder.build(); Git git = new Git(repository)) {
			String head = repository.resolve("HEAD").getName();
			List<String> paths = Arrays.asList("pom.xml", "README.md", ".gitignore",
					"src/main/java/org/codetracker/BaseTracker.java", "src/main/java/org/codetracker/AbstractTracker.java",
					"src/main/java/org/codetracker/MethodTrackerImpl.java", "src/main/java/org/codetracker/MethodTrackerChangeHistory.java",
					"src/main/java/org/codetracker/BlockTrackerImpl.java", "src/main/java/org/codetracker/BlockTrackerChangeHistory.java",
					"src/main/java/org/codetracker/VariableTrackerImpl.java", "src/main/java/org/codetracker/AttributeTrackerImpl.java",
					"src/main/java/org/codetracker/ClassTrackerImpl.java", "src/main/java/org/codetracker/ClassTrackerChangeHistory.java",
					"src/main/java/org/codetracker/FileTrackerImpl.java", "src/main/java/org/codetracker/FileTrackerWithLocalFilesImpl.java",
					"src/main/java/org/codetracker/CommentTrackerImpl.java", "src/main/java/org/codetracker/AnnotationTrackerImpl.java",
					"src/main/java/org/codetracker/ImportTrackerImpl.java", "src/main/java/org/codetracker/BaseTrackerWithLocalFiles.java",
					"src/main/java/org/codetracker/util/GitRepository.java", "src/main/java/org/codetracker/util/CodeElementLocator.java",
					"src/main/java/org/codetracker/change/Change.java", "src/main/java/org/codetracker/change/ChangeFactory.java",
					"src/main/java/org/codetracker/element/Method.java", "src/main/java/org/codetracker/element/Block.java",
					"src/main/java/org/codetracker/rest/RESTHandler.java", "src/main/java/org/codetracker/Main.java",
					"src/main/java/org/codetracker/experiment/AbstractExperimentStarter.java",
					"src/test/java/org/codetracker/util/MethodOracleTest.java", "AGENTS.md");
			int nonEmpty = 0;
			for (String path : paths) {
				List<String> expected = logCommand(repository, head, path);
				assertEquals(expected, BaseTracker.getCommits(repository, head, path, git), path);
				if (!expected.isEmpty())
					nonEmpty++;
			}
			assertTrue(nonEmpty >= 20, "paths with history: " + nonEmpty);
		}
	}

	private static List<String> logCommand(Repository repository, String start, String path) throws Exception {
		try (Git git = new Git(repository)) {
			Iterable<RevCommit> log = git.log().add(repository.resolve(start)).addPath(path).setRevFilter(RevFilter.ALL).call();
			return StreamSupport.stream(log.spliterator(), false).map(ObjectId::getName).collect(Collectors.toList());
		}
	}

	private static List<String> gitLog(Path dir, String start, String path) throws Exception {
		Process process = new ProcessBuilder("git", "log", "--format=%H", start, "--", path).directory(dir.toFile()).start();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
			List<String> lines = reader.lines().collect(Collectors.toList());
			assertEquals(0, process.waitFor(), String.join("\n", lines));
			return lines;
		}
	}

	private void write(String name, String content) throws Exception {
		Files.write(dir.resolve(name), content.getBytes(StandardCharsets.UTF_8));
	}

	private static void commit(Git git, String message, long time) throws Exception {
		git.add().addFilepattern(".").call();
		PersonIdent ident = new PersonIdent("test", "test@example.com", 1_000_000_000_000L + time * 1000L, 0);
		git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).setSign(false).call();
	}
}
