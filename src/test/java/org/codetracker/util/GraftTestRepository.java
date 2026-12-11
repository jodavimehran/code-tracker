package org.codetracker.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;

/**
 * Builds a repository with two unrelated histories that a graft joins:
 * A (old root, adds Foo.java) and B (new root, same tree as A), then C (changes Foo.foo's body).
 * The graft file is not written; tests write the content they need.
 */
public class GraftTestRepository implements AutoCloseable {
	public static final String FILE = "src/Foo.java";
	public final Git git;
	public final Repository repository;
	public final RevCommit a;
	public final RevCommit b;
	public final RevCommit c;

	public GraftTestRepository(Path dir) throws Exception {
		git = Git.init().setDirectory(dir.toFile()).setInitialBranch("old").call();
		repository = git.getRepository();
		write(dir, "public class Foo {\n    public int foo(int x) {\n        int y = x + 1;\n        return y;\n    }\n}\n");
		a = commit("A", 1_000_000_000L);
		git.checkout().setOrphan(true).setName("new").call();
		b = commit("B", 1_100_000_000L);
		write(dir, "public class Foo {\n    public int foo(int x) {\n        int y = x + 2;\n        return y * 2;\n    }\n}\n");
		c = commit("C", 1_200_000_000L);
	}

	private void write(Path dir, String content) throws IOException {
		Path file = dir.resolve(FILE);
		Files.createDirectories(file.getParent());
		Files.write(file, content.getBytes(StandardCharsets.UTF_8));
	}

	private RevCommit commit(String message, long seconds) throws Exception {
		git.add().addFilepattern(".").call();
		PersonIdent ident = new PersonIdent("test", "test@example.com", seconds * 1000L, 0);
		return git.commit().setMessage(message).setAuthor(ident).setCommitter(ident).setSign(false).call();
	}

	public void writeGrafts(String content) throws IOException {
		File info = new File(repository.getDirectory(), "info");
		info.mkdirs();
		Files.write(new File(info, "grafts").toPath(), content.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public void close() {
		git.close();
	}
}
