package org.codetracker;

import java.util.Collections;
import java.util.Map;
import java.util.function.BiPredicate;

import org.codetracker.api.CodeElement;
import org.codetracker.api.Version;
import org.codetracker.element.Attribute;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Block;
import org.refactoringminer.api.RefactoringMinerTimedOutException;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.decomposition.UMLOperationBodyMapper;
import gr.uom.java.xmi.diff.UMLAttributeDiff;

/** The statements that a file tracker follows in the initializer of an attribute, i.e., in its lambdas and anonymous classes. */
class AttributeStatements {
	private final Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap;
	private final Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> nestedProgramElementMap;

	AttributeStatements(Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap,
			Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> nestedProgramElementMap) {
		this.programElementMap = programElementMap;
		this.nestedProgramElementMap = nestedProgramElementMap;
	}

	/** Checks if an element exists in a non-first parent of a merge commit, which is followed too. */
	interface FollowedParent {
		boolean hasElement(BiPredicate<UMLModel, Version> hasElement) throws Exception;
	}

	/** Follows the statements to the earlier version of the attribute. */
	void follow(Attribute leftAttribute, Attribute rightAttribute, FollowedParent followedParent) throws Exception {
		UMLOperationBodyMapper mapper = null;
		for (CodeElement key : programElementMap.keySet()) {
			Block rightBlock = currentStatement(key, rightAttribute);
			if (rightBlock == null)
				continue;
			if (mapper == null)
				mapper = initializerMapper(leftAttribute, rightAttribute);
			BlockTrackerChangeHistory history = (BlockTrackerChangeHistory) programElementMap.get(key);
			history.poll();
			UMLOperationBodyMapper firstParentMapper = mapper;
			if (!followedParent.hasElement((model, version) -> isUnchangedOnlyIn(model, version, rightAttribute, rightBlock, firstParentMapper, history)) &&
					!history.checkBodyOfMatchedOperations(rightAttribute.getVersion(), leftAttribute.getVersion(), rightBlock::equalIdentifierIgnoringVersion, mapper)) {
				history.addedAttribute(rightAttribute, rightBlock, leftAttribute.getVersion());
			}
			nestedProgramElementMap.putAll(history.getNested());
		}
	}

	/** Adds the statements that are new with the attribute. */
	void add(Attribute rightAttribute, Version parentVersion) {
		for (CodeElement key : programElementMap.keySet()) {
			Block rightBlock = currentStatement(key, rightAttribute);
			if (rightBlock != null) {
				BlockTrackerChangeHistory history = (BlockTrackerChangeHistory) programElementMap.get(key);
				history.poll();
				history.addedAttribute(rightAttribute, rightBlock, parentVersion);
			}
		}
	}

	/** The statement in the attribute whose history is given by the key, or null if it has none. */
	private Block currentStatement(CodeElement key, Attribute rightAttribute) {
		if (!(key instanceof Block))
			return null;
		Block currentBlock = ((BlockTrackerChangeHistory) programElementMap.get(key)).peek();
		if (currentBlock == null || currentBlock.isAdded() || !currentBlock.getIdentifierIgnoringVersion().startsWith(rightAttribute.getIdentifierIgnoringVersion() + "$"))
			return null;
		return rightAttribute.findBlockWithoutName(currentBlock::equalIdentifierIgnoringVersion);
	}

	private static boolean isUnchangedOnlyIn(UMLModel parentModel, Version parentVersion, Attribute rightAttribute, Block rightBlock,
			UMLOperationBodyMapper firstParentMapper, BlockTrackerChangeHistory history) {
		Attribute parentAttribute = AbstractTracker.getAttribute(parentModel, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
		return parentAttribute != null &&
				history.checkUnchangedOnlyInNonFirstParent(() -> firstParentMapper, initializerMapper(parentAttribute, rightAttribute), parentVersion, rightBlock);
	}

	/** Maps the statements in the initializers, or null if an attribute has no initializer. */
	private static UMLOperationBodyMapper initializerMapper(Attribute leftAttribute, Attribute rightAttribute) {
		try {
			return new UMLAttributeDiff(leftAttribute.getUmlAttribute(), rightAttribute.getUmlAttribute(), Collections.emptyList()).getInitializerMapper().orElse(null);
		} catch (RefactoringMinerTimedOutException e) {
			throw new IllegalStateException(e);
		}
	}
}
