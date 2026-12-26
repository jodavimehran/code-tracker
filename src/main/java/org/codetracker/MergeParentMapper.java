package org.codetracker;

import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.refactoringminer.api.RefactoringMinerTimedOutException;

import gr.uom.java.xmi.UMLInitializer;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLOperation;
import gr.uom.java.xmi.VariableDeclarationContainer;
import gr.uom.java.xmi.decomposition.UMLOperationBodyMapper;
import gr.uom.java.xmi.diff.UMLClassBaseDiff;

/** Maps the statements of a method in a merge commit to those of the method with the same signature in one of its parents. */
class MergeParentMapper {
    private MergeParentMapper() {
    }

    /** Returns null if the parent does not have a method with the same signature. */
    static UMLOperationBodyMapper map(UMLModel parentModel, Version parentVersion, UMLModel mergeModel, Method mergeMethod) {
        Method parentMethod = AbstractTracker.getMethod(parentModel, parentVersion, mergeMethod::equalIdentifierIgnoringVersionAndDocumentAndBody);
        if (parentMethod == null)
            return null;
        VariableDeclarationContainer left = parentMethod.getUmlOperation();
        VariableDeclarationContainer right = mergeMethod.getUmlOperation();
        UMLClassBaseDiff classDiff = AbstractTracker.lightweightClassDiff(parentModel, mergeModel, left, right);
        try {
            if (left instanceof UMLOperation && right instanceof UMLOperation)
                return new UMLOperationBodyMapper((UMLOperation) left, (UMLOperation) right, classDiff);
            if (left instanceof UMLInitializer && right instanceof UMLInitializer)
                return new UMLOperationBodyMapper((UMLInitializer) left, (UMLInitializer) right, classDiff);
            return null;
        } catch (RefactoringMinerTimedOutException e) {
            throw new IllegalStateException("Mapping " + mergeMethod.getName() + " to parent " + parentVersion.getId() + " timed out", e);
        }
    }
}
