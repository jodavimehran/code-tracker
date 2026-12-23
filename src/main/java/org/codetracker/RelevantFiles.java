package org.codetracker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.AbstractTracker.CommitModel;
import org.codetracker.element.Class;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.UMLClassBaseDiff;
import gr.uom.java.xmi.diff.UMLClassMoveDiff;
import gr.uom.java.xmi.diff.UMLModelDiff;

/**
 * Finds where a class comes from when its own file in the parent commit does not have it. A commit that moves a package
 * changes hundreds of files, but only a few of them can affect one class: its own file, and the files of the classes
 * whose move changes its imports. All files are compared only when these are not enough to be sure.
 */
final class RelevantFiles {
    private static final Pattern IMPORT = Pattern.compile("\\bimport\\s+(?:static\\s+)?([\\w.]+(?:\\.\\*)?)\\s*;");

    private RelevantFiles() {
    }

    static UMLModelDiff diff(CommitModel commitModel, Class rightClass) throws Exception {
        String path = rightClass.getFilePath();
        if (path.endsWith(".java") && commitModel.fileContentsCurrentTrimmed.containsKey(path)) {
            if (commitModel.fileContentsBeforeTrimmed.isEmpty()) {
                //the class is new, whatever the other files of the commit have
                return diff(commitModel, rightClass, Collections.emptySet(), Collections.singleton(path));
            }
            String leftPath = leftPath(commitModel, path);
            if (leftPath != null) {
                Set<String> before = new HashSet<>(Collections.singleton(leftPath));
                Set<String> current = new HashSet<>(Collections.singleton(path));
                addFilesOfChangedImports(commitModel, before, current, leftPath, path);
                UMLModelDiff diff = diff(commitModel, rightClass, before, current);
                if (isMovedWithoutNewMembers(diff, rightClass)) {
                    return diff;
                }
            }
        }
        return diff(commitModel, rightClass, commitModel.fileContentsBeforeTrimmed.keySet(), commitModel.fileContentsCurrentTrimmed.keySet());
    }

    private static UMLModelDiff diff(CommitModel commitModel, Class rightClass, Set<String> before, Set<String> current) throws Exception {
        Map<String, String> contentsBefore = restrict(commitModel.fileContentsBeforeTrimmed, before);
        Map<String, String> contentsCurrent = restrict(commitModel.fileContentsCurrentTrimmed, current);
        CommitModel restricted = new CommitModel(commitModel.parentCommitId, commitModel.repositoryDirectoriesBefore, commitModel.fileContentsBeforeOriginal, contentsBefore,
                commitModel.repositoryDirectoriesCurrent, commitModel.fileContentsCurrentOriginal, contentsCurrent,
                commitModel.renamedFilesHint, commitModel.moveSourceFolderRefactorings, commitModel.renamedModuleRefactorings,
                commitModel.commitTime, commitModel.authoredTime, commitModel.commitAuthorName);
        Pair<UMLModel, UMLModel> models = AbstractTracker.getUMLModelPair(restricted, rightClass, s -> true, false);
        return models.getLeft().diff(models.getRight());
    }

    private static Map<String, String> restrict(Map<String, String> contents, Set<String> paths) {
        Map<String, String> restricted = new LinkedHashMap<>(contents);
        restricted.keySet().retainAll(paths);
        return restricted;
    }

    /** The earlier version of the file, or null if it is not certain, i.e., the file name changes or another file has the same name. */
    private static String leftPath(CommitModel commitModel, String path) {
        Set<String> before = commitModel.fileContentsBeforeTrimmed.keySet();
        String leftPath = before.contains(path) ? path : null;
        if (leftPath == null) {
            for (Map.Entry<String, String> rename : commitModel.renamedFilesHint.entrySet()) {
                if (rename.getValue().equals(path)) {
                    leftPath = rename.getKey();
                }
            }
        }
        if (leftPath == null || !before.contains(leftPath) || !fileName(leftPath).equals(fileName(path))) {
            return null;
        }
        for (String other : before) {
            if (!other.equals(leftPath) && fileName(other).equals(fileName(path))) {
                return null;
            }
        }
        return leftPath;
    }

    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** An import changes also when the imported class moves in the same commit, and only the comparison of that class shows it. */
    private static void addFilesOfChangedImports(CommitModel commitModel, Set<String> before, Set<String> current, String leftPath, String path) {
        Set<String> filesBefore = commitModel.fileContentsBeforeTrimmed.keySet();
        Set<String> filesCurrent = commitModel.fileContentsCurrentTrimmed.keySet();
        Set<String> importsBefore = imports(commitModel.fileContentsBeforeTrimmed.get(leftPath));
        Set<String> importsCurrent = imports(commitModel.fileContentsCurrentTrimmed.get(path));
        Set<String> changedImports = new HashSet<>(importsBefore);
        changedImports.addAll(importsCurrent);
        changedImports.removeIf(name -> importsBefore.contains(name) && importsCurrent.contains(name));
        for (String changedImport : changedImports) {
            addReferredFiles(changedImport, filesBefore, before);
            addReferredFiles(changedImport, filesCurrent, current);
        }
        for (Map.Entry<String, String> rename : commitModel.renamedFilesHint.entrySet()) {
            if (before.contains(rename.getKey()) || current.contains(rename.getValue())) {
                before.add(rename.getKey());
                current.add(rename.getValue());
            }
        }
        //the other version of a file whose path does not change; files that the commit does not have are ignored
        before.addAll(current);
        current.addAll(before);
    }

    private static Set<String> imports(String content) {
        Set<String> imports = new HashSet<>();
        Matcher matcher = IMPORT.matcher(content);
        while (matcher.find()) {
            imports.add(matcher.group(1));
        }
        return imports;
    }

    private static void addReferredFiles(String importedName, Set<String> files, Set<String> referred) {
        boolean wildcard = importedName.endsWith(".*");
        String name = wildcard ? importedName.substring(0, importedName.length() - 2) : importedName;
        //the imported name may be a member or an inner class: a.B.c refers to the file a/B.java
        List<String> suffixes = new ArrayList<>();
        for (String prefix = name; prefix.contains("."); prefix = prefix.substring(0, prefix.lastIndexOf('.'))) {
            suffixes.add("/" + prefix.replace('.', '/') + ".java");
        }
        String folder = "/" + name.replace('.', '/');
        for (String file : files) {
            String path = "/" + file;
            if (wildcard && path.substring(0, path.lastIndexOf('/')).endsWith(folder) || suffixes.stream().anyMatch(path::endsWith)) {
                referred.add(file);
            }
        }
    }

    /** A new member may come from any file of the commit, so then the relevant files are not enough. */
    private static boolean isMovedWithoutNewMembers(UMLModelDiff diff, Class rightClass) {
        String path = rightClass.getFilePath();
        for (UMLClass addedClass : diff.getAddedClasses()) {
            if (addedClass.getSourceFile().equals(path)) {
                return false;
            }
        }
        List<UMLClassBaseDiff> classDiffs = new ArrayList<>();
        classDiffs.addAll(diff.getCommonClassDiffList());
        classDiffs.addAll(diff.getClassMoveDiffList());
        classDiffs.addAll(diff.getInnerClassMoveDiffList());
        classDiffs.addAll(diff.getClassRenameDiffList());
        for (UMLClassBaseDiff classDiff : classDiffs) {
            if (classDiff.getNextClass().getSourceFile().equals(path) && (!classDiff.getAddedOperations().isEmpty() || !classDiff.getAddedAttributes().isEmpty())) {
                return false;
            }
        }
        for (UMLClassMoveDiff moveDiff : diff.getClassMoveDiffList()) {
            if (moveDiff.getNextClass().getSourceFile().equals(path) && moveDiff.getNextClass().getName().equals(rightClass.getUmlClass().getName())) {
                return true;
            }
        }
        return false;
    }
}
