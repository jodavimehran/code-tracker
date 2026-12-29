package org.codetracker;

import java.util.ArrayList;
import java.util.List;

import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringMinerTimedOutException;

import gr.uom.java.xmi.UMLAbstractClass;
import gr.uom.java.xmi.decomposition.UMLOperationBodyMapper;
import gr.uom.java.xmi.diff.AddClassAnnotationRefactoring;
import gr.uom.java.xmi.diff.AddMethodAnnotationRefactoring;
import gr.uom.java.xmi.diff.MoveAnnotationRefactoring;
import gr.uom.java.xmi.diff.RemoveClassAnnotationRefactoring;
import gr.uom.java.xmi.diff.RemoveMethodAnnotationRefactoring;
import gr.uom.java.xmi.diff.UMLClassBaseDiff;
import gr.uom.java.xmi.diff.UMLModelDiff;

/**
 * RefactoringMiner reports an annotation that moves between a class and one of its methods as a Move Annotation, and not as an
 * annotation change of the class and of the method. The trackers need both of these changes to follow the class and the method.
 */
final class MovedAnnotations {
    private MovedAnnotations() {
    }

    static List<Refactoring> refactorings(UMLModelDiff modelDiff) throws RefactoringMinerTimedOutException {
        List<Refactoring> refactorings = new ArrayList<>(modelDiff.getRefactorings());
        for (UMLClassBaseDiff classDiff : AbstractTracker.getAllClassesDiff(modelDiff)) {
            addAnnotationChanges(classDiff, refactorings);
        }
        return refactorings;
    }

    static List<Refactoring> refactorings(UMLClassBaseDiff classDiff) throws RefactoringMinerTimedOutException {
        List<Refactoring> refactorings = new ArrayList<>(classDiff.getRefactorings());
        addAnnotationChanges(classDiff, refactorings);
        return refactorings;
    }

    private static void addAnnotationChanges(UMLClassBaseDiff classDiff, List<Refactoring> refactorings) {
        UMLAbstractClass classBefore = classDiff.getOriginalClass();
        UMLAbstractClass classAfter = classDiff.getNextClass();
        for (Refactoring refactoring : classDiff.getRefactoringsBeforePostProcessing()) {
            if (refactoring instanceof MoveAnnotationRefactoring) {
                MoveAnnotationRefactoring move = (MoveAnnotationRefactoring) refactoring;
                boolean toClass = move.getMovedAnnotationProvider() == classAfter;
                add(refactorings, toClass ?
                        new AddClassAnnotationRefactoring(move.getMovedAnnotation(), classBefore, classAfter) :
                        new RemoveClassAnnotationRefactoring(move.getOriginalAnnotation(), classBefore, classAfter));
                for (UMLOperationBodyMapper mapper : classDiff.getOperationBodyMapperList()) {
                    if (toClass && mapper.getOperation1() == move.getOriginalAnnotationProvider()) {
                        add(refactorings, new RemoveMethodAnnotationRefactoring(move.getOriginalAnnotation(), mapper.getOperation1(), mapper.getOperation2()));
                    }
                    else if (!toClass && mapper.getOperation2() == move.getMovedAnnotationProvider()) {
                        add(refactorings, new AddMethodAnnotationRefactoring(move.getMovedAnnotation(), mapper.getOperation1(), mapper.getOperation2()));
                    }
                }
            }
        }
    }

    /** The same annotation of a class can move to many methods. */
    private static void add(List<Refactoring> refactorings, Refactoring refactoring) {
        if (!refactorings.contains(refactoring)) {
            refactorings.add(refactoring);
        }
    }
}
