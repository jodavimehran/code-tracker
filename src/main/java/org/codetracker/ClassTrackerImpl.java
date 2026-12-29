package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLType;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.ClassTracker;
import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.api.History.HistoryInfo;
import org.codetracker.change.Change;
import org.codetracker.change.ChangeFactory;
import org.codetracker.element.Class;
import org.codetracker.element.Package;
import org.codetracker.util.Background;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.refactoringminer.api.Refactoring;

import java.util.*;
import java.util.stream.Collectors;

public class ClassTrackerImpl extends BaseTracker implements ClassTracker {
    private final ClassTrackerChangeHistory changeHistory;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    public ClassTrackerImpl(Repository repository, String startCommitId, String filePath, String className, int classDeclarationLineNumber) {
        super(repository, startCommitId, filePath);
        this.changeHistory = new ClassTrackerChangeHistory(className, classDeclarationLineNumber);
    }

    @Override
    public History<Class> track() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Class start = getClass(umlModel, startVersion, changeHistory::isStartClass);
            if (start == null) {
                return null;
            }
            start.setStart(true);
            changeHistory.get().addNode(start);

            changeHistory.addFirst(start);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            //what the last step read of the parent
            UMLModel lastLeftModel = null;
            String lastParentCommitId = null;
            String lastPath = null;
            while (!changeHistory.isEmpty()) {
                Class currentClass = changeHistory.poll();
                if (currentClass.isAdded()) {
                    commits = null;
                    continue;
                }
                if (commits == null || !currentClass.getFilePath().equals(lastFileName)) {
                    lastFileName = currentClass.getFilePath();
                    commits = getCommits(repository, currentClass.getVersion().getId(), lastFileName, git);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (analysedCommits.containsAll(commits))
                    break;
                final String currentClassFilePath = currentClass.getFilePath();
                //the lines of the class in the last version read, so that the commits that do not touch them are not parsed;
                //after a change, the last step read the version of the class that it queued
                UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentClass.getVersion().getId()) && lastPath.equals(currentClassFilePath) ?
                        UntouchedMethodCheck.carry(currentClass, lastLeftModel, untouchedMethodCheck.content(repository, lastParentCommitId, lastPath)) : null;
                for (String commitId : commits) {
                    if (analysedCommits.contains(commitId))
                        continue;
                    analysedCommits.add(commitId);

                    Version currentVersion = gitRepository.getVersion(commitId);
                    String parentCommitId = gitRepository.getParentId(commitId);
                    Version parentVersion = gitRepository.getVersion(parentCommitId);
                    if (carried != null) {
                        UntouchedMethodCheck.Carried skipped = "0".equals(parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                                untouchedMethodCheck.content(repository, commitId, currentClassFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentClassFilePath));
                        if (skipped != null) {
                            //NO CHANGE, as the step would find it
                            historyReport.analysedCommitsPlusPlus();
                            historyReport.step2PlusPlus();
                            carried = skipped;
                            continue;
                        }
                    }

                    //most steps need both versions
                    Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentClassFilePath)));
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentClassFilePath));
                    Class rightClass = getClass(rightModel, currentVersion, currentClass::equalIdentifierIgnoringVersion);
                    if (rightClass == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Class leftClass = Class.of(rightClass.getUmlClass(), parentVersion);
                        changeHistory.get().handleAdd(leftClass, rightClass, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftClass);
                        break;
                    }
                    UMLModel leftModel = left.get();
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(rightClass.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    lastLeftModel = leftModel;
                    lastParentCommitId = parentCommitId;
                    lastPath = currentClassFilePath;
                    //NO CHANGE
                    Class leftClass = getClass(leftModel, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                    if (leftClass != null) {
                        UMLType leftSuperclass = leftClass.getUmlClass().getSuperclass();
                        UMLType rightSuperclass = rightClass.getUmlClass().getSuperclass();
                        if (leftSuperclass != null && rightSuperclass != null) {
                            if (!leftSuperclass.equals(rightSuperclass)) {
                                changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                                changeHistory.get().connectRelatedNodes();
                            }
                        }
                        else if (leftSuperclass != null && rightSuperclass == null) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        else if (leftSuperclass == null && rightSuperclass != null) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        if (!leftClass.getUmlClass().getImplementedInterfaces().equals(rightClass.getUmlClass().getImplementedInterfaces())) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.INTERFACE_LIST_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        historyReport.step2PlusPlus();
                        carried = leftClass.getFilePath().equals(currentClassFilePath) ?
                                UntouchedMethodCheck.carry(leftClass, leftModel, untouchedMethodCheck.content(repository, parentCommitId, currentClassFilePath)) : null;
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightClass.getFilePath(), (model, version) -> getClass(model, version, rightClass::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

//                    //Local Refactoring
//                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel, new HashMap<>());
//                    {
//                        List<Refactoring> refactorings = umlModelDiffLocal.getRefactorings();
//
//                        Set<Class> classRefactored = analyseClassRefactorings(refactorings, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion);
//                        boolean refactored = !classRefactored.isEmpty();
//                        if (refactored) {
//                            Set<Class> leftSideClasses = new HashSet<>(classRefactored);
//                            leftSideClasses.forEach(classes::addFirst);
//                            historyReport.step4PlusPlus();
//                            break;
//                        }
//                    }
                    carried = null;
                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightClass, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightClass) != null)) {
                        SourceFolderMove move = sourceFolderMove(getCommits(repository, parentCommitId, rightClass.getFilePath(), git), rightClass);
                        if (move != null)
                            move.addTo(changeHistory.get(), rightClass);
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //All refactorings
                    {
                        CommitModel commitModel = getCommitModel(commitId);
                        if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, true);
                            UMLModelDiff umlModelDiffPartial = umlModelPairPartial.getLeft().diff(umlModelPairPartial.getRight());
                            List<Refactoring> refactoringsPartial = MovedAnnotations.refactorings(umlModelDiffPartial);
                            Set<Class> classRefactored = changeHistory.analyseClassRefactorings(refactoringsPartial, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                            boolean refactored = !classRefactored.isEmpty();
                            if (refactored) {
                                Set<Class> leftSideClasses = new HashSet<>(classRefactored);
                                leftSideClasses.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                        if (isAddedInCommitWithoutEarlierFiles(commitModel, rightClass, currentVersion, parentVersion)) {
                            historyReport.step5PlusPlus();
                            break;
                        }
                        {
//                            Set<String> fileNames = getRightSideFileNames(rightClass.getFilePath(), rightClass.getUmlClass().getName(), Collections.emptySet(), commitModel, umlModelDiffLocal);
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            List<Refactoring> refactorings = MovedAnnotations.refactorings(umlModelDiffAll);

                            Set<Class> classRefactored = changeHistory.analyseClassRefactorings(refactorings, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                            boolean refactored = !classRefactored.isEmpty();
                            if (refactored) {
                                Set<Class> leftSideClasses = new HashSet<>(classRefactored);
                                leftSideClasses.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }

                            if (changeHistory.isClassAdded(umlModelDiffAll, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion)) {
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                    }
                }
            }
            return new HistoryImpl<>(changeHistory.get().getCompleteGraph(), historyReport);
        }
    }

    public HistoryInfo<Class> blame() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Class startClass = getClass(umlModel, startVersion, changeHistory::isStartClass);
            if (startClass == null) {
                return null;
            }
            startClass.checkClosingBracket(changeHistory.getClassDeclarationLineNumber());
            Package startPackage = startClass.findPackage(changeHistory::isStartComment);
            startClass.setStart(true);
            changeHistory.get().addNode(startClass);

            changeHistory.addFirst(startClass);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            //what the last step read of the parent
            UMLModel lastLeftModel = null;
            String lastParentCommitId = null;
            String lastPath = null;
            while (!changeHistory.isEmpty()) {
                History.HistoryInfo<Class> blame = startPackage != null ? changeHistory.blameReturn(startPackage) : changeHistory.blameReturn(startClass);
                if (blame != null) return blame;
                Class currentClass = changeHistory.poll();
                if (currentClass.isAdded()) {
                    commits = null;
                    continue;
                }
                if (commits == null || !currentClass.getFilePath().equals(lastFileName)) {
                    lastFileName = currentClass.getFilePath();
                    commits = getCommits(repository, currentClass.getVersion().getId(), lastFileName, git);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (analysedCommits.containsAll(commits))
                    break;
                final String currentClassFilePath = currentClass.getFilePath();
                //the lines of the class in the last version read, so that the commits that do not touch them are not parsed;
                //after a change, the last step read the version of the class that it queued
                UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentClass.getVersion().getId()) && lastPath.equals(currentClassFilePath) ?
                        UntouchedMethodCheck.carry(currentClass, lastLeftModel, untouchedMethodCheck.content(repository, lastParentCommitId, lastPath)) : null;
                for (String commitId : commits) {
                    if (analysedCommits.contains(commitId))
                        continue;
                    analysedCommits.add(commitId);

                    Version currentVersion = gitRepository.getVersion(commitId);
                    String parentCommitId = gitRepository.getParentId(commitId);
                    Version parentVersion = gitRepository.getVersion(parentCommitId);
                    if (carried != null) {
                        UntouchedMethodCheck.Carried skipped = "0".equals(parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                                untouchedMethodCheck.content(repository, commitId, currentClassFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentClassFilePath));
                        if (skipped != null) {
                            //NO CHANGE, as the step would find it
                            historyReport.analysedCommitsPlusPlus();
                            historyReport.step2PlusPlus();
                            carried = skipped;
                            continue;
                        }
                    }

                    //most steps need both versions
                    Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentClassFilePath)));
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentClassFilePath));
                    Class rightClass = getClass(rightModel, currentVersion, currentClass::equalIdentifierIgnoringVersion);
                    if (rightClass == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Class leftClass = Class.of(rightClass.getUmlClass(), parentVersion);
                        changeHistory.get().handleAdd(leftClass, rightClass, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftClass);
                        break;
                    }
                    UMLModel leftModel = left.get();
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(rightClass.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    lastLeftModel = leftModel;
                    lastParentCommitId = parentCommitId;
                    lastPath = currentClassFilePath;
                    //NO CHANGE
                    Class leftClass = getClass(leftModel, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                    if (leftClass != null) {
                        UMLType leftSuperclass = leftClass.getUmlClass().getSuperclass();
                        UMLType rightSuperclass = rightClass.getUmlClass().getSuperclass();
                        if (leftSuperclass != null && rightSuperclass != null) {
                            if (!leftSuperclass.equals(rightSuperclass)) {
                                changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                                changeHistory.get().connectRelatedNodes();
                            }
                        }
                        else if (leftSuperclass != null && rightSuperclass == null) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        else if (leftSuperclass == null && rightSuperclass != null) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.SUPERCLASS_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        if (!leftClass.getUmlClass().getImplementedInterfaces().equals(rightClass.getUmlClass().getImplementedInterfaces())) {
                            changeHistory.get().addChange(leftClass, rightClass, ChangeFactory.forClass(Change.Type.INTERFACE_LIST_CHANGE));
                            changeHistory.get().connectRelatedNodes();
                        }
                        historyReport.step2PlusPlus();
                        carried = leftClass.getFilePath().equals(currentClassFilePath) ?
                                UntouchedMethodCheck.carry(leftClass, leftModel, untouchedMethodCheck.content(repository, parentCommitId, currentClassFilePath)) : null;
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightClass.getFilePath(), (model, version) -> getClass(model, version, rightClass::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

                    carried = null;
                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightClass, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightClass) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //All refactorings
                    {
                        CommitModel commitModel = getCommitModel(commitId);
                        if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, true);
                            UMLModelDiff umlModelDiffPartial = umlModelPairPartial.getLeft().diff(umlModelPairPartial.getRight());
                            List<Refactoring> refactoringsPartial = MovedAnnotations.refactorings(umlModelDiffPartial);
                            Set<Class> classRefactored = changeHistory.analyseClassRefactorings(refactoringsPartial, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                            boolean refactored = !classRefactored.isEmpty();
                            if (refactored) {
                                Set<Class> leftSideClasses = new HashSet<>(classRefactored);
                                leftSideClasses.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                        if (isAddedInCommitWithoutEarlierFiles(commitModel, rightClass, currentVersion, parentVersion)) {
                            historyReport.step5PlusPlus();
                            break;
                        }
                        {
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            List<Refactoring> refactorings = MovedAnnotations.refactorings(umlModelDiffAll);

                            Set<Class> classRefactored = changeHistory.analyseClassRefactorings(refactorings, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                            boolean refactored = !classRefactored.isEmpty();
                            if (refactored) {
                                Set<Class> leftSideClasses = new HashSet<>(classRefactored);
                                leftSideClasses.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }

                            if (changeHistory.isClassAdded(umlModelDiffAll, currentVersion, parentVersion, rightClass::equalIdentifierIgnoringVersion)) {
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Records the class as new, without comparing all the files of the commit, if the commit has no file before it that the class could come from. */
    private boolean isAddedInCommitWithoutEarlierFiles(CommitModel commitModel, Class rightClass, Version currentVersion, Version parentVersion) throws Exception {
        if (!commitModel.fileContentsBeforeOriginal.isEmpty())
            return false;
        Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, true);
        Class addedClass = getClass(umlModelPairPartial.getRight(), currentVersion, rightClass::equalIdentifierIgnoringVersion);
        if (addedClass == null)
            return false;
        Class leftClass = Class.of(addedClass.getUmlClass(), parentVersion);
        changeHistory.get().handleAdd(leftClass, rightClass, "new class");
        changeHistory.get().connectRelatedNodes();
        changeHistory.addFirst(leftClass);
        return true;
    }
}
