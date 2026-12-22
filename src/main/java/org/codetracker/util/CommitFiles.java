package org.codetracker.util;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.PathFilterGroup;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

/**
 * The files and directories of a commit that a model is created from, as RefactoringMiner's {@code populateFileContents}
 * gives them, without walking the whole tree of the commit for a few files.
 */
public class CommitFiles {
	private CommitFiles() {
	}

	/** The contents of those of the given files that the commit has, by path, in the order of the commit's tree. */
	public static Map<String, String> contents(Repository repository, RevCommit commit, Set<String> filePaths) throws IOException {
		Map<String, String> contents = new LinkedHashMap<>();
		if (filePaths.isEmpty())
			return contents;
		try (TreeWalk treeWalk = new TreeWalk(repository)) {
			treeWalk.addTree(commit.getTree());
			treeWalk.setRecursive(true);
			treeWalk.setFilter(PathFilterGroup.createFromStrings(filePaths));
			while (treeWalk.next()) {
				//the filter also accepts the files below a given path
				if (filePaths.contains(treeWalk.getPathString()))
					contents.put(treeWalk.getPathString(), new String(repository.open(treeWalk.getObjectId(0)).getBytes(), StandardCharsets.UTF_8));
			}
		}
		return contents;
	}

	/**
	 * The directories of the commit with source files, listed when the set is first read: RefactoringMiner reads them only to
	 * tell whether a class moved to a new directory, and listing them walks the whole tree.
	 */
	public static Set<String> directories(Repository repository, RevCommit commit) {
		return new AbstractSet<String>() {
			private Set<String> directories;

			private synchronized Set<String> directories() {
				if (directories == null) {
					Set<String> listed = new LinkedHashSet<>();
					try {
						GitHistoryRefactoringMinerImpl.populateFileContents(repository, commit, Collections.emptySet(), new HashMap<>(), listed);
					} catch (Exception e) {
						throw new IllegalStateException("Could not list the directories of " + commit.getName(), e);
					}
					directories = listed;
				}
				return directories;
			}

			@Override
			public boolean contains(Object directory) {
				return directories().contains(directory);
			}

			@Override
			public Iterator<String> iterator() {
				return directories().iterator();
			}

			@Override
			public int size() {
				return directories().size();
			}
		};
	}
}
