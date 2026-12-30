package org.codetracker;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.ImportTracker;
import org.codetracker.api.Version;
import org.codetracker.element.Class;
import org.codetracker.element.Import;
import org.codetracker.util.Background;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.refactoringminer.api.Refactoring;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.diff.MoveSourceFolderRefactoring;
import gr.uom.java.xmi.diff.UMLAbstractClassDiff;
import gr.uom.java.xmi.diff.UMLClassBaseDiff;
import gr.uom.java.xmi.diff.UMLModelDiff;

public class ImportTrackerImpl extends BaseTracker implements ImportTracker {
    private final ImportTrackerChangeHistory changeHistory;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    public ImportTrackerImpl(Repository repository, String startCommitId, String filePath, String className, int classDeclarationLineNumber,
            CodeElementType codeElementType, int importStartLineNumber, int importEndLineNumber) {
        super(repository, startCommitId, filePath);
        this.changeHistory = new ImportTrackerChangeHistory(className, classDeclarationLineNumber, codeElementType, importStartLineNumber, importEndLineNumber);
    }

    public History.HistoryInfo<Import> blame() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Class startClass = getClass(umlModel, startVersion, changeHistory::isStartClass);
            if (startClass == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getClassName(), changeHistory.getClassDeclarationLineNumber());
            }
            Import startImport = startClass.findImport(changeHistory::isStartImport);
            if (startImport == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getImportType().name(), changeHistory.getImportStartLineNumber());
            }
            changeHistory.get().addNode(startImport);
            
            changeHistory.addFirst(startImport);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            //what the last step read of the parent
            UMLModel lastLeftModel = null;
            String lastParentCommitId = null;
            String lastPath = null;
            while (!changeHistory.isEmpty()) {
                History.HistoryInfo<Import> blame = changeHistory.blameReturn();
                if (blame != null) return blame;
                Import currentImport = changeHistory.poll();
                if (currentImport.isAdded()) {
                    commits = null;
                    continue;
                }
                if (commits == null || !currentImport.getFilePath().equals(lastFileName)) {
                    lastFileName = currentImport.getFilePath();
                    commits = getCommits(repository, currentImport.getVersion().getId(), currentImport.getFilePath(), git);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (analysedCommits.containsAll(commits))
                    continue;
                final String currentImportFilePath = currentImport.getFilePath();
                //the lines of the import and its class in the last version read, so that the commits that do not touch them are not parsed;
                //after a change, the last step read the version of the import that it queued
                UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentImport.getVersion().getId()) && lastPath.equals(currentImportFilePath) ?
                        UntouchedMethodCheck.carry(currentImport, lastLeftModel, untouchedMethodCheck.content(repository, lastParentCommitId, lastPath)) : null;
                for (String commitId : commits) {
                    if (analysedCommits.contains(commitId))
                        continue;
                    //System.out.println("processing " + commitId);
                    analysedCommits.add(commitId);
                    Version currentVersion = gitRepository.getVersion(commitId);
                    String parentCommitId = gitRepository.getParentId(commitId);
                    Version parentVersion = gitRepository.getVersion(parentCommitId);
                    if (carried != null) {
                        UntouchedMethodCheck.Carried skipped = "0".equals(parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                                untouchedMethodCheck.content(repository, commitId, currentImportFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentImportFilePath));
                        if (skipped != null) {
                            //NO CHANGE, as the step would find it
                            historyReport.analysedCommitsPlusPlus();
                            historyReport.step2PlusPlus();
                            carried = skipped;
                            continue;
                        }
                    }
                    Class currentClass = Class.of(currentImport.getClazz(), currentVersion);
                    //most steps need both versions
                    Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentImportFilePath)));
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentClass.getFilePath()));
                    Class rightClass = getClass(rightModel, currentVersion, currentClass::equalIdentifierIgnoringVersion);
                    if (rightClass == null) {
                        continue;
                    }
                    String rightClassName = rightClass.getUmlClass().getName();
                    String rightClassSourceFolder = rightClass.getUmlClass().getLocationInfo().getSourceFolder();
                    Import rightImport = rightClass.findImport(currentImport::equalIdentifierIgnoringVersion);
                    if (rightImport == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Class leftClass = Class.of(rightClass.getUmlClass(), parentVersion);
                        Import leftImport = Import.of(rightImport.getUmlImport(), leftClass);
                        changeHistory.get().handleAdd(leftImport, rightImport, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftImport);
                        break;
                    }
                    UMLModel leftModel = left.get();
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(currentClass.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    lastLeftModel = leftModel;
                    lastParentCommitId = parentCommitId;
                    lastPath = currentImportFilePath;
                    carried = null;
                    Class leftClass = getClass(leftModel, parentVersion, rightClass::equalIdentifierIgnoringVersion);
                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if ((leftClass == null || leftClass.findImport(rightImport::equalIdentifierIgnoringVersion) == null) &&
                            existsInNonFirstParent(commitId, rightClass.getFilePath(), (model, version) -> { Class l = getClass(model, version, rightClass::equalIdentifierIgnoringVersion); return l != null && l.findImport(rightImport::equalIdentifierIgnoringVersion) != null; })) {
                        historyReport.step2PlusPlus();
                        continue;
                    }
                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if ((leftClass == null || leftClass.findImport(rightImport::equalIdentifierIgnoringVersion) == null) &&
                            existsInOtherFolderOfNonFirstParent(commitId, rightClass, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightClass, rightImport) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //NO CHANGE
                    if (leftClass != null) {
                        historyReport.step2PlusPlus();
                        UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(leftClass.getUmlClass(), rightClass.getUmlClass());
                        boolean found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, lightweightClassDiff);
                        if (found) {
                            //continue with the import that the step queued, so that no older entry is left in the queue
                            break;
                        }
                        continue;
                    }

                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
                    {
                        //Local Refactoring
                        UMLAbstractClassDiff classDiff = getUMLClassDiff(umlModelDiffLocal, rightClassSourceFolder, rightClassName);
                        boolean found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, classDiff);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                    }
                    //All refactorings
                    {
                        CommitModel commitModel = getCommitModel(commitId);
                        if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                            String leftFilePath = null;
                            for (MoveSourceFolderRefactoring ref : commitModel.moveSourceFolderRefactorings) {
                                if (ref.getIdenticalFilePaths().containsValue(currentImport.getFilePath())) {
                                    for (Map.Entry<String, String> entry : ref.getIdenticalFilePaths().entrySet()) {
                                        if (entry.getValue().equals(currentImport.getFilePath())) {
                                            leftFilePath = entry.getKey();
                                            break;
                                        }
                                    }
                                    if (leftFilePath != null) {
                                        break;
                                    }
                                }
                            }
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, currentClass.getFilePath(), s -> true, true);
                            if (leftFilePath != null) {
                                boolean found = false;
                                for (UMLClass umlClass : umlModelPairPartial.getLeft().getClassList()) {
                                    //the nested classes of the file have no import diff
                                    if (umlClass.getSourceFile().equals(leftFilePath) && umlClass.getName().equals(rightClassName)) {
                                        UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(umlClass, rightClass.getUmlClass());
                                        found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, lightweightClassDiff);
                                        if (found) {
                                            break;
                                        }
                                    }
                                }
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                            else {
                                UMLModelDiff umlModelDiffPartial = umlModelPairPartial.getLeft().diff(umlModelPairPartial.getRight());
                                //List<Refactoring> refactoringsPartial = umlModelDiffPartial.getRefactorings();
                                UMLAbstractClassDiff classDiff = getUMLClassDiff(umlModelDiffPartial, rightClassSourceFolder, rightClassName);
                                boolean found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, classDiff);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                        }
                        {
                            //Set<String> fileNames = getRightSideFileNames(currentClass.getFilePath(), currentClass.getUmlClass().getName(), Collections.emptySet(), commitModel, umlModelDiffLocal);
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, rightClass.getFilePath(), s -> true, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            Set<Refactoring> moveRenameClassRefactorings = umlModelDiffAll.getMoveRenameClassRefactorings();
                            UMLClassBaseDiff classDiff = umlModelDiffAll.getUMLClassDiff(rightClass.getUmlClass().getName());
                            if (classDiff != null) {
                                boolean found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, classDiff);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }

                            UMLAbstractClassDiff umlClassDiff = getUMLClassDiff(umlModelDiffAll, rightClassSourceFolder, rightClassName);
                            if (umlClassDiff != null) {
                                boolean found = changeHistory.checkBodyOfMatchedClasses(currentVersion, parentVersion, rightImport::equalIdentifierIgnoringVersion, umlClassDiff);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }

                            if (isClassAdded(umlModelDiffAll, rightClass.getUmlClass().getName())) {
                                Import importBefore = Import.of(rightImport.getUmlImport(), rightImport.getClazz(), parentVersion);
                                changeHistory.get().handleAdd(importBefore, rightImport, "added with class");
                                changeHistory.add(importBefore);
                                changeHistory.get().connectRelatedNodes();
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
}
