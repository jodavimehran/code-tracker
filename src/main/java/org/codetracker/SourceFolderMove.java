package org.codetracker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

import org.codetracker.api.Version;
import org.codetracker.change.Change;
import org.codetracker.change.ChangeFactory;
import org.codetracker.element.Annotation;
import org.codetracker.element.Attribute;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Block;
import org.codetracker.element.Class;
import org.codetracker.element.Comment;
import org.codetracker.element.Import;
import org.codetracker.element.Method;
import org.codetracker.element.Variable;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.VariableDeclarationContainer;
import gr.uom.java.xmi.diff.MoveSourceFolderRefactoring;
import gr.uom.java.xmi.diff.MovedClassToAnotherSourceFolder;

/**
 * The commit that moved a file to another source folder in one branch, while the branch merged later kept the old one. The
 * history of an element that comes from the merged branch does not pass through this commit, but the move is part of it.
 */
class SourceFolderMove {
    private final String pathBefore, pathAfter;
    private final UMLModel modelBefore, modelAfter;
    private final Version versionBefore, versionAfter;

    SourceFolderMove(String pathBefore, UMLModel modelBefore, Version versionBefore, String pathAfter, UMLModel modelAfter, Version versionAfter) {
        this.pathBefore = pathBefore;
        this.modelBefore = modelBefore;
        this.versionBefore = versionBefore;
        this.pathAfter = pathAfter;
        this.modelAfter = modelAfter;
        this.versionAfter = versionAfter;
    }

    /** Adds the move to the history of a method that a merge takes from another source folder. */
    void addTo(ChangeHistory<Method> changeHistory, Method inMerge) {
        addTo(changeHistory, getMethodLike(inMerge, modelBefore, versionBefore), getMethodLike(inMerge, modelAfter, versionAfter), inMerge, ChangeFactory.forMethod(Change.Type.CONTAINER_CHANGE));
    }

    /** Adds the move to the history of an attribute that a merge takes from another source folder. */
    void addTo(ChangeHistory<Attribute> changeHistory, Attribute inMerge) {
        Predicate<Attribute> sameName = attribute -> attribute.getUmlAttribute().getClassName().equals(inMerge.getUmlAttribute().getClassName()) &&
                attribute.getUmlAttribute().getName().equals(inMerge.getUmlAttribute().getName());
        addTo(changeHistory, AbstractTracker.getAttribute(modelBefore, versionBefore, sameName), AbstractTracker.getAttribute(modelAfter, versionAfter, sameName),
                inMerge, ChangeFactory.forAttribute(Change.Type.CONTAINER_CHANGE));
    }

    /** Adds the move to the history of a class that a merge takes from another source folder. */
    void addTo(ChangeHistory<Class> changeHistory, Class inMerge) {
        Predicate<Class> sameName = clazz -> clazz.getUmlClass().getName().equals(inMerge.getUmlClass().getName());
        addTo(changeHistory, AbstractTracker.getClass(modelBefore, versionBefore, sameName), AbstractTracker.getClass(modelAfter, versionAfter, sameName),
                inMerge, ChangeFactory.forClass(Change.Type.CONTAINER_CHANGE));
    }

    /** The method with the same class, name and parameter types, or else the only one with the same class and name; null if there is none. */
    private static Method getMethodLike(Method method, UMLModel model, Version version) {
        VariableDeclarationContainer operation = method.getUmlOperation();
        List<Method> sameName = new ArrayList<>();
        Method sameParameters = AbstractTracker.getMethod(model, version, candidate -> {
            VariableDeclarationContainer other = candidate.getUmlOperation();
            if (!other.getClassName().equals(operation.getClassName()) || !other.getName().equals(operation.getName()))
                return false;
            sameName.add(candidate);
            return other.getParameterTypeList().equals(operation.getParameterTypeList());
        });
        return sameParameters != null ? sameParameters : sameName.size() == 1 ? sameName.get(0) : null;
    }

    /** Records the move of the element, and that the merge has it; nothing if the file did not have the element when it moved. */
    private <T extends BaseCodeElement> void addTo(ChangeHistory<T> changeHistory, T before, T after, T inMerge, ChangeFactory containerChange) {
        if (before == null || after == null)
            return;
        changeHistory.addChange(before, after, containerChange.refactoring(new MoveSourceFolderRefactoring(
                new MovedClassToAnotherSourceFolder(modelBefore.getClassList().get(0), modelAfter.getClassList().get(0), pathBefore, pathAfter))));
        changeHistory.addChange(after, inMerge, ChangeFactory.of(Change.Type.NO_CHANGE));
        changeHistory.connectRelatedNodes();
    }

    /** Continues with the method of the model that is identical to the method of the merge, except for the source folder; null if there is none. */
    static Method follow(AbstractChangeHistory<Method> changeHistory, UMLModel model, Version version, Method inMerge) {
        return follow(changeHistory, getIdenticalMethod(model, version, inMerge), inMerge);
    }

    static Attribute follow(AbstractChangeHistory<Attribute> changeHistory, UMLModel model, Version version, Attribute inMerge) {
        return follow(changeHistory, getIdenticalAttribute(model, version, inMerge), inMerge);
    }

    static Class follow(AbstractChangeHistory<Class> changeHistory, UMLModel model, Version version, Class inMerge) {
        return follow(changeHistory, getIdenticalClass(model, version, inMerge), inMerge);
    }

    /** Continues with the block of the method in the model that is identical to the method of the merge, except for the source folder. */
    static Block follow(AbstractChangeHistory<Block> changeHistory, UMLModel model, Version version, Method methodInMerge, Block inMerge) {
        Method method = getIdenticalMethod(model, version, methodInMerge);
        return follow(changeHistory, method == null ? null : method.findBlock(block -> equalIgnoringSourceFolder(block, inMerge)), inMerge);
    }

    static Variable follow(AbstractChangeHistory<Variable> changeHistory, UMLModel model, Version version, Method methodInMerge, Variable inMerge) {
        Method method = getIdenticalMethod(model, version, methodInMerge);
        return follow(changeHistory, method == null ? null : method.findVariable(variable -> equalIgnoringSourceFolder(variable, inMerge)), inMerge);
    }

    static Import follow(AbstractChangeHistory<Import> changeHistory, UMLModel model, Version version, Class classInMerge, Import inMerge) {
        Class clazz = getIdenticalClass(model, version, classInMerge);
        return follow(changeHistory, clazz == null ? null : clazz.findImport(candidate -> equalIgnoringSourceFolder(candidate, inMerge)), inMerge);
    }

    /** Continues with the comment of the method, attribute or class in the model that is identical to the one of the merge, except for the source folder. */
    static Comment follow(AbstractChangeHistory<Comment> changeHistory, UMLModel model, Version version, BaseCodeElement containerInMerge, Comment inMerge) {
        BaseCodeElement container = getIdenticalContainer(model, version, containerInMerge);
        Predicate<Comment> identical = comment -> equalIgnoringSourceFolder(comment, inMerge);
        Comment inParent = container instanceof Method ? ((Method) container).findComment(identical) :
                container instanceof Attribute ? ((Attribute) container).findComment(identical) :
                container instanceof Class ? ((Class) container).findComment(identical) : null;
        return follow(changeHistory, inParent, inMerge);
    }

    static Annotation follow(AbstractChangeHistory<Annotation> changeHistory, UMLModel model, Version version, BaseCodeElement containerInMerge, Annotation inMerge) {
        BaseCodeElement container = getIdenticalContainer(model, version, containerInMerge);
        Predicate<Annotation> identical = annotation -> equalIgnoringSourceFolder(annotation, inMerge);
        Annotation inParent = container instanceof Method ? ((Method) container).findAnnotation(identical) :
                container instanceof Attribute ? ((Attribute) container).findAnnotation(identical) :
                container instanceof Class ? ((Class) container).findAnnotation(identical) : null;
        return follow(changeHistory, inParent, inMerge);
    }

    private static BaseCodeElement getIdenticalContainer(UMLModel model, Version version, BaseCodeElement inMerge) {
        return inMerge instanceof Method ? getIdenticalMethod(model, version, (Method) inMerge) :
                inMerge instanceof Attribute ? getIdenticalAttribute(model, version, (Attribute) inMerge) : getIdenticalClass(model, version, (Class) inMerge);
    }

    private static Attribute getIdenticalAttribute(UMLModel model, Version version, Attribute inMerge) {
        return AbstractTracker.getAttribute(model, version, attribute -> equalIgnoringSourceFolder(attribute, inMerge));
    }

    private static Class getIdenticalClass(UMLModel model, Version version, Class inMerge) {
        return AbstractTracker.getClass(model, version, clazz -> equalIgnoringSourceFolder(clazz, inMerge));
    }

    /** The method of the model that is identical to the given one, except for the source folder; null if there is none. */
    static Method getIdenticalMethod(UMLModel model, Version version, Method inMerge) {
        return AbstractTracker.getMethod(model, version, method -> equalIgnoringSourceFolder(method, inMerge));
    }

    private static <T extends BaseCodeElement> T follow(AbstractChangeHistory<T> changeHistory, T inParent, T inMerge) {
        if (inParent != null) {
            changeHistory.get().addChange(inParent, inMerge, ChangeFactory.of(Change.Type.NO_CHANGE));
            changeHistory.get().connectRelatedNodes();
            changeHistory.add(inParent);
        }
        return inParent;
    }

    /** The path of the element's file, starting with its package; null if the file is not in the source folder of the element. */
    static String pathInSourceFolder(BaseCodeElement element) {
        String sourceFolder = element.getLocation().getSourceFolder();
        return element.getFilePath().startsWith(sourceFolder) ? element.getFilePath().substring(sourceFolder.length()) : null;
    }

    /** The only path that has the file of the element in another source folder; null if there is none, or more than one. */
    static String fileInOtherSourceFolder(Collection<String> paths, BaseCodeElement element) {
        String pathInSourceFolder = pathInSourceFolder(element);
        String found = null;
        for (String path : paths) {
            if (pathInSourceFolder != null && ("/" + path).endsWith("/" + pathInSourceFolder) && !path.equals(element.getFilePath())) {
                if (found != null)
                    return null;
                found = path;
            }
        }
        return found;
    }

    /** Whether the elements have the same identifier, except for their versions and source folders. */
    private static boolean equalIgnoringSourceFolder(BaseCodeElement element1, BaseCodeElement element2) {
        String identifier1 = element1.getIdentifierIgnoringVersion(), identifier2 = element2.getIdentifierIgnoringVersion();
        String sourceFolder1 = element1.getLocation().getSourceFolder(), sourceFolder2 = element2.getLocation().getSourceFolder();
        return identifier1.startsWith(sourceFolder1) && identifier2.startsWith(sourceFolder2) &&
                identifier1.substring(sourceFolder1.length()).equals(identifier2.substring(sourceFolder2.length()));
    }
}
