package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.codetracker.api.CodeTracker;
import org.codetracker.api.History;
import org.codetracker.element.Attribute;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A field whose new name and type come from a class that is extracted in the same commit is a new field, and not a renamed one. */
public class AttributeRenameBlameTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	/** Writes a file that belongs to the next commit. */
	private void write(String path, String content) throws Exception {
		Files.createDirectories(dir.resolve(path).getParent());
		Files.write(dir.resolve(path), content.getBytes(StandardCharsets.UTF_8));
		r.git.add().addFilepattern(path).call();
	}

	private static String worker(String className) {
		return "package p;\n" +
				"class " + className + " {\n" +
				"	private int steps;\n" +
				"	void start() {\n" +
				"		steps = 0;\n" +
				"	}\n" +
				"	void next(int count) {\n" +
				"		steps += count;\n" +
				"	}\n" +
				"}\n";
	}

	private static String user(String type, String name, String limitType) {
		return "package p;\n" +
				"class A {\n" +
				"	private final " + type + " " + name + ";\n" +
				"	private " + limitType + " limit;\n" +
				"	A(" + type + " " + name + ") {\n" +
				"		this." + name + " = " + name + ";\n" +
				"	}\n" +
				"	void run() {\n" +
				"		" + name + ".start();\n" +
				"		" + name + ".next(1);\n" +
				"	}\n" +
				"}\n";
	}

	/** The number of the commit, and its changes. */
	private String describe(History.HistoryInfo<? extends BaseCodeElement> info) {
		return info == null ? "no commit" : r.commits.indexOf(info.getCommitId()) + " " +
				info.getChangeList().stream().map(c -> c.getType().getTitle()).sorted().collect(Collectors.joining("+"));
	}

	/** Checks the history of the field, and that its line is credited to the last commit of the history. */
	private void assertField(String name, int line, String... expectedHistory) throws Exception {
		String startCommit = r.commits.get(r.commits.size() - 1);
		History<Attribute> history = CodeTracker.attributeTracker().repository(r.git.getRepository()).filePath(PATH)
				.startCommitId(startCommit).attributeName(name).attributeDeclarationLineNumber(line).build().track();
		assertEquals(Arrays.asList(expectedHistory), history.getHistoryInfoList().stream().map(this::describe).collect(Collectors.toList()));
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), startCommit, PATH);
		tracker.blame();
		assertEquals(expectedHistory[expectedHistory.length - 1], describe(tracker.getBlameInfo().get(line)));
	}

	@Test
	public void anotherFieldGetsANewType() throws Exception {
		write("src/p/Worker.java", worker("Worker"));
		r.commit(PATH, user("Worker", "worker", "int"), "commit 0");
		write("src/p/Engine.java", "package p;\ninterface Engine {\n	void start();\n	void next(int count);\n}\n");
		r.commit(PATH, user("Engine", "engine", "long"), "commit 1");
		assertField("limit", 4, "0 introduced", "1 type change");
	}

	@Test
	public void renamedType() throws Exception {
		write("src/p/Worker.java", worker("Worker"));
		r.commit(PATH, user("Worker", "worker", "int"), "commit 0");
		r.git.rm().addFilepattern("src/p/Worker.java").call();
		write("src/p/Engine.java", worker("Engine"));
		r.commit(PATH, user("Engine", "engine", "int"), "commit 1");
		assertField("engine", 3, "0 introduced", "1 rename+type change");
	}

	/** The new file declares FastEngine, and not the type of the field. */
	@Test
	public void typeNameThatIsTheEndOfANewType() throws Exception {
		write("src/p/Worker.java", worker("Worker"));
		write("src/p/Engine.java", worker("Engine"));
		r.commit(PATH, user("Worker", "worker", "int"), "commit 0");
		write("src/p/FastEngine.java", "package p;\nclass FastEngine extends Engine {\n}\n");
		r.commit(PATH, user("Engine", "engine", "int"), "commit 1");
		assertField("engine", 3, "0 introduced", "1 rename+type change");
	}

	/** Like the attribute "initializer" of the class PluginLoader in mockito. */
	@Test
	public void extractedClass() throws Exception {
		r.commit(PATH,
				"package p;\n" +
				"class A {\n" +
				"	private final java.util.List<String> names;\n" +
				"	A(java.util.List<String> names) {\n" +
				"		this.names = names;\n" +
				"	}\n" +
				"	String load(String key) {\n" +
				"		for (String name : names) {\n" +
				"			if (name.startsWith(key)) {\n" +
				"				return name.substring(key.length());\n" +
				"			}\n" +
				"		}\n" +
				"		return null;\n" +
				"	}\n" +
				"}\n", "commit 0");
		write("src/p/Finder.java",
				"package p;\n" +
				"class Finder {\n" +
				"	private final java.util.List<String> names;\n" +
				"	Finder(java.util.List<String> names) {\n" +
				"		this.names = names;\n" +
				"	}\n" +
				"	String find(String key) {\n" +
				"		for (String name : names) {\n" +
				"			if (name.startsWith(key)) {\n" +
				"				return name.substring(key.length());\n" +
				"			}\n" +
				"		}\n" +
				"		return null;\n" +
				"	}\n" +
				"}\n");
		r.commit(PATH,
				"package p;\n" +
				"class A {\n" +
				"	private final Finder finder;\n" +
				"	A(java.util.List<String> names) {\n" +
				"		this.finder = new Finder(names);\n" +
				"	}\n" +
				"	String load(String key) {\n" +
				"		return finder.find(key);\n" +
				"	}\n" +
				"}\n", "commit 1");
		assertField("finder", 3, "1 introduced");
	}
}
