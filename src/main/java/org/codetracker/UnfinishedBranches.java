package org.codetracker;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.codetracker.api.CodeElement;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Class;
import org.codetracker.element.Package;

/**
 * The branches that a file tracker left to follow a merged branch, which has the file in another source folder.
 * The merged branch may not have all elements of the file, so that the tracker returns to the remaining commits of these branches.
 */
class UnfinishedBranches {
	private final Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap;
	private final Deque<Branch> branches = new ArrayDeque<>();

	UnfinishedBranches(Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap) {
		this.programElementMap = programElementMap;
	}

	void add(Class clazz, List<String> commits, HashSet<String> analysedCommits) {
		branches.push(new Branch(clazz, commits, new HashSet<>(analysedCommits)));
	}

	boolean isEmpty() {
		return branches.isEmpty();
	}

	/** Checks if there is a branch to return to, and an element whose introduction is not found yet. */
	boolean hasOpenHistories() {
		return !isEmpty() && programElementMap.entrySet().stream().anyMatch(entry -> isOpen(entry.getKey(), entry.getValue()));
	}

	private static boolean isOpen(CodeElement startElement, AbstractChangeHistory<? extends BaseCodeElement> changeHistory) {
		//the package declaration is credited with the history of the class
		return !(startElement instanceof Package) && changeHistory.get().getCompleteGraph().getNodeList().stream().noneMatch(CodeElement::isAdded);
	}

	/** Returns to the last branch, where the elements whose introduction is already found are not followed again. */
	Branch poll() {
		programElementMap.forEach((startElement, changeHistory) -> {
			if (!isOpen(startElement, changeHistory))
				changeHistory.setCurrent(null);
		});
		return branches.pop();
	}

	static class Branch {
		final Class clazz;
		final List<String> commits;
		final HashSet<String> analysedCommits;

		private Branch(Class clazz, List<String> commits, HashSet<String> analysedCommits) {
			this.clazz = clazz;
			this.commits = commits;
			this.analysedCommits = analysedCommits;
		}
	}
}
