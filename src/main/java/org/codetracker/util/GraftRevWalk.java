package org.codetracker.util;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.AnyObjectId;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.util.SystemReader;

/**
 * A RevWalk that applies the parents listed in .git/info/grafts, which JGit ignores, like the git command line does.
 * The grafted commits are parsed and their parents are replaced as soon as the walk is created (and again after dispose()),
 * so that every later access to their parents, including the direct reads of TreeRevFilter and the parent rewriting of
 * path-limited walks, sees the grafted parents. All other commits are read as RevWalk reads them: from the repository's
 * commit-graph, if there is one and core.commitGraph is set. git writes no commit-graph while there is a graft file, so
 * the file must be moved away while the graph is written.
 */
public class GraftRevWalk extends RevWalk {
	static {
		//JGit reads the changed paths of a commit-graph only with this setting, which it takes from its own configuration and
		//not from the repository's, when it first loads the graph. It is set in memory and never saved.
		try {
			SystemReader.getInstance().getJGitConfig().setBoolean("commitGraph", null, "readChangedPaths", true);
		} catch (IOException | ConfigInvalidException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	private final Map<ObjectId, List<ObjectId>> grafts;

	public GraftRevWalk(Repository repository) throws IOException {
		super(repository);
		this.grafts = readGrafts(repository);
		applyGrafts();
	}

	private static Map<ObjectId, List<ObjectId>> readGrafts(Repository repository) throws IOException {
		if (repository.getDirectory() == null)
			return Collections.emptyMap();
		File file = new File(new File(repository.getDirectory(), "info"), "grafts");
		if (!file.isFile())
			return Collections.emptyMap();
		Map<ObjectId, List<ObjectId>> grafts = new LinkedHashMap<>();
		List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i).trim();
			if (line.isEmpty() || line.startsWith("#"))
				continue;
			try {
				String[] ids = line.split("\\s+");
				List<ObjectId> parents = new ArrayList<>();
				for (int j = 1; j < ids.length; j++)
					parents.add(ObjectId.fromString(ids[j]));
				grafts.put(ObjectId.fromString(ids[0]), parents);
			} catch (IllegalArgumentException e) {
				throw new IOException("Malformed line " + (i + 1) + " in " + file + ": " + line, e);
			}
		}
		return grafts;
	}

	private void applyGrafts() throws IOException {
		for (Map.Entry<ObjectId, List<ObjectId>> graft : grafts.entrySet()) {
			GraftedCommit commit = (GraftedCommit) lookupCommit(graft.getKey());
			parseHeaders(commit);
			RevCommit[] parents = new RevCommit[graft.getValue().size()];
			for (int i = 0; i < parents.length; i++)
				parents[i] = lookupCommit(graft.getValue().get(i));
			commit.setGraftedParents(parents);
		}
	}

	@Override
	protected RevCommit createCommit(AnyObjectId id) {
		return isGrafted(id) ? new GraftedCommit(id) : super.createCommit(id);
	}

	@Override
	protected RevCommit createCommit(AnyObjectId id, int priority) {
		return isGrafted(id) ? new GraftedCommit(id, priority) : super.createCommit(id, priority);
	}

	/** Whether the parents of the commit are replaced; only then it must not come from the commit-graph, which has the original ones. */
	private boolean isGrafted(AnyObjectId id) {
		return grafts != null && grafts.containsKey(id);
	}

	@Override
	public void dispose() {
		super.dispose();
		try {
			applyGrafts();
		} catch (IOException e) {
			throw new IllegalStateException("Could not apply the grafts again after dispose()", e);
		}
	}

	private static class GraftedCommit extends RevCommit {
		GraftedCommit(AnyObjectId id) {
			super(id);
		}

		GraftedCommit(AnyObjectId id, int priority) {
			super(id, priority);
		}

		void setGraftedParents(RevCommit[] grafted) {
			this.parents = grafted;
		}
	}
}
