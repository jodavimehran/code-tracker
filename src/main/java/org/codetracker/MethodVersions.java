package org.codetracker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.codetracker.api.CodeElement;
import org.codetracker.api.Version;
import org.codetracker.element.Annotation;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Block;
import org.codetracker.element.Comment;
import org.codetracker.element.Method;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.decomposition.AbstractStatement;
import gr.uom.java.xmi.decomposition.UMLOperationBodyMapper;

/**
 * The versions of each method that a file tracker follows. A merge can combine changes of its parents in a method, so that some
 * statements come from the first parent, and others from the merged branch. From there on, the version of the method in the
 * merged branch is followed too, with the statements, comments and annotations that only this branch has unchanged. Each of them
 * belongs to a single version, until both versions become the same. The changes of the method itself are those of its first version.
 */
class MethodVersions {
	private final Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap;
	private final Map<Method, List<MethodTrackerChangeHistory>> branches = new HashMap<>();
	/** The elements that belong to the version of a merged branch. */
	private final Map<CodeElement, MethodTrackerChangeHistory> branchOfElement = new HashMap<>();
	/** The merged branch whose version is processed now, or null for the first version. */
	private MethodTrackerChangeHistory current;

	MethodVersions(Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap) {
		this.programElementMap = programElementMap;
	}

	/** The same method in another source folder. RefactoringMiner can match the local class of a moved method with the one of another method. */
	static Method sameMethodInOtherSourceFolder(UMLModel leftModel, Version parentVersion, Method rightMethod) {
		String sourceFolder = rightMethod.getUmlOperation().getLocationInfo().getSourceFolder();
		if (!rightMethod.getIdentifierIgnoringVersion().startsWith(sourceFolder))
			return null;
		String identifier = rightMethod.getIdentifierIgnoringVersion().substring(sourceFolder.length());
		return AbstractTracker.getMethod(leftModel, parentVersion, leftMethod -> {
			String leftSourceFolder = leftMethod.getUmlOperation().getLocationInfo().getSourceFolder();
			return !leftSourceFolder.equals(sourceFolder) && leftMethod.getIdentifierIgnoringVersion().equals(leftSourceFolder + identifier);
		});
	}

	/** The methods of the start commit. */
	List<Method> startMethods() {
		List<Method> methods = new ArrayList<>();
		for (CodeElement key : programElementMap.keySet()) {
			if (key instanceof Method) {
				methods.add((Method) key);
			}
		}
		return methods;
	}

	/** The versions of a method, starting with the first one. The versions of merged branches that became the same as the first one are dropped. */
	List<MethodTrackerChangeHistory> of(Method startMethod) {
		MethodTrackerChangeHistory first = (MethodTrackerChangeHistory) programElementMap.get(startMethod);
		List<MethodTrackerChangeHistory> versions = new ArrayList<>();
		versions.add(first);
		Iterator<MethodTrackerChangeHistory> iterator = branches.getOrDefault(startMethod, Collections.emptyList()).iterator();
		while (iterator.hasNext()) {
			MethodTrackerChangeHistory branch = iterator.next();
			if (isSameMethod(first, branch)) {
				iterator.remove();
				branchOfElement.values().removeIf(b -> b == branch);
			}
			else {
				versions.add(branch);
			}
		}
		return versions;
	}

	private static boolean isSameMethod(MethodTrackerChangeHistory first, MethodTrackerChangeHistory branch) {
		if (first.elements.size() > 1 || branch.elements.size() > 1)
			return false;
		Method method1 = first.isEmpty() ? first.getCurrent() : first.peek();
		Method method2 = branch.isEmpty() ? branch.getCurrent() : branch.peek();
		return method1 != null && method2 != null && !method1.isAdded() && !method2.isAdded() && method1.equalIdentifierIgnoringVersion(method2);
	}

	/** Selects the version of the given history. */
	void select(MethodTrackerChangeHistory history) {
		current = branches.values().stream().anyMatch(histories -> histories.contains(history)) ? history : null;
	}

	void selectFirst() {
		current = null;
	}

	/** Checks if the element belongs to the selected version of its method. */
	boolean isInSelected(CodeElement element) {
		return branchOfElement.get(element) == current;
	}

	/** Adds the nested blocks, which start to be tracked now, to the selected version. */
	void addNested(Map<Block, BlockTrackerChangeHistory> nested) {
		if (current != null) {
			for (Block block : nested.keySet())
				if (!programElementMap.containsKey(block))
					branchOfElement.putIfAbsent(block, current);
		}
	}

	/**
	 * Moves the elements of the selected version, which are unchanged in a non-first parent of a merge commit, but not in the first
	 * one, to a new version of the method, i.e., the one in that parent.
	 *
	 * @param firstParentMapper maps the method in the first parent to the one in the merge
	 * @param parentMapper      maps the method in the non-first parent to the one in the merge
	 * @param nestedElements    gets the nested blocks that start to be tracked
	 */
	void followMergedBranch(Method startMethod, Method rightMethod, Supplier<UMLOperationBodyMapper> firstParentMapper, UMLOperationBodyMapper parentMapper, Version parentVersion,
			Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> nestedElements) {
		MethodTrackerChangeHistory selected = current;
		MethodTrackerChangeHistory branch = new MethodTrackerChangeHistory(startMethod.getUmlOperation().getName(), startMethod.getLocation().getStartLine());
		branch.setStart(startMethod);
		branch.setCurrent(Method.of(parentMapper.getContainer1(), parentVersion));
		Map<String, AbstractStatement> rightBlockIndex = rightMethod.blockIndex();
		boolean followed = false;
		for (CodeElement key : programElementMap.keySet()) {
			if (branchOfElement.get(key) != selected)
				continue;
			if (key instanceof Block) {
				BlockTrackerChangeHistory history = (BlockTrackerChangeHistory) programElementMap.get(key);
				Block rightBlock = history.isEmpty() ? null : rightMethod.findBlock(rightBlockIndex, history.peek().getIdentifierIgnoringVersion());
				if (rightBlock == null)
					continue;
				Block block = history.poll();
				if (!history.checkUnchangedOnlyInNonFirstParent(firstParentMapper, parentMapper, parentVersion, rightBlock)) {
					history.addFirst(block);
					continue;
				}
				current = branch;
				addNested(history.getNested());
				current = selected;
				nestedElements.putAll(history.getNested());
			}
			else if (key instanceof Comment) {
				CommentTrackerChangeHistory history = (CommentTrackerChangeHistory) programElementMap.get(key);
				Comment rightComment = history.isEmpty() ? null : rightMethod.findComment(history.peek()::equalIdentifierIgnoringVersion);
				if (rightComment == null)
					continue;
				Comment comment = history.poll();
				if (!history.checkUnchangedOnlyInNonFirstParent(firstParentMapper, parentMapper, parentVersion, rightComment)) {
					history.addFirst(comment);
					continue;
				}
			}
			else if (key instanceof Annotation) {
				AnnotationTrackerChangeHistory history = (AnnotationTrackerChangeHistory) programElementMap.get(key);
				Annotation rightAnnotation = history.isEmpty() ? null : rightMethod.findAnnotation(history.peek()::equalIdentifierIgnoringVersion);
				if (rightAnnotation == null)
					continue;
				Annotation annotation = history.poll();
				if (!history.checkUnchangedOnlyInNonFirstParent(firstParentMapper, parentMapper, parentVersion, rightAnnotation)) {
					history.addFirst(annotation);
					continue;
				}
			}
			else {
				continue;
			}
			branchOfElement.put(key, branch);
			followed = true;
		}
		if (followed)
			branches.computeIfAbsent(startMethod, m -> new ArrayList<>()).add(branch);
	}
}
