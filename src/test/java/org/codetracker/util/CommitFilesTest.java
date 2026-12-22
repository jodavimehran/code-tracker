package org.codetracker.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

/** CommitFiles gives what RefactoringMiner's populateFileContents gives. */
public class CommitFilesTest {
	@TempDir
	Path dir;
	private ObjectId commitId;

	@BeforeEach
	public void commit() throws Exception {
		try (Git git = Git.init().setDirectory(dir.toFile()).call()) {
			for (String path : Arrays.asList("Root.java", "a/b/c/A.java", "a/b/B.java", "a/b.txt", "d/readme.txt", "e/f/x.c")) {
				Files.createDirectories(dir.resolve(path).getParent());
				Files.write(dir.resolve(path), ("// \u00e9 " + path + "\r\nclass X {}\n").getBytes(StandardCharsets.UTF_8));
			}
			git.add().addFilepattern(".").call();
			commitId = git.commit().setMessage("files").setAuthor("test", "test@example.com").setCommitter("test", "test@example.com").setSign(false).call().getId();
		}
	}

	@Test
	public void sameContentsAndDirectoriesAsRefactoringMiner() throws Exception {
		//a missing file, and one whose path starts as another's
		Set<String> paths = new LinkedHashSet<>(Arrays.asList("e/f/x.c", "a/b/c/A.java", "a/b/B.java", "a/b/Missing.java", "a/b"));
		try (Git git = Git.open(dir.toFile()); RevWalk walk = new RevWalk(git.getRepository())) {
			RevCommit commit = walk.parseCommit(commitId);
			Map<String, String> contents = new LinkedHashMap<>();
			Set<String> directories = new LinkedHashSet<>();
			GitHistoryRefactoringMinerImpl.populateFileContents(git.getRepository(), commit, paths, contents, directories);
			assertEquals(3, contents.size());

			Map<String, String> read = CommitFiles.contents(git.getRepository(), commit, paths);
			assertEquals(new ArrayList<>(contents.entrySet()), new ArrayList<>(read.entrySet()));
			assertEquals(new ArrayList<>(directories), new ArrayList<>(CommitFiles.directories(git.getRepository(), commit)));
		}
	}

	@Test
	public void directoriesAreNotListedUntilRead() throws Exception {
		try (Git git = Git.open(dir.toFile()); RevWalk walk = new RevWalk(git.getRepository())) {
			//a commit that is not parsed has no tree to list
			RevCommit commit = walk.lookupCommit(commitId);
			Set<String> directories = CommitFiles.directories(git.getRepository(), commit);
			walk.parseCommit(commit);
			assertTrue(directories.contains("a/b/c"));
		}
	}
}
