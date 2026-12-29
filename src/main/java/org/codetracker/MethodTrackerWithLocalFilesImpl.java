package org.codetracker;

import gr.uom.java.xmi.*;
import gr.uom.java.xmi.diff.*;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.api.Version;
import org.codetracker.change.Change;
import org.codetracker.change.ChangeFactory;
import org.codetracker.element.Method;
import org.codetracker.util.Background;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringType;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

public class MethodTrackerWithLocalFilesImpl extends BaseTrackerWithLocalFiles implements MethodTracker {
    private final MethodTrackerChangeHistory changeHistory;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();
    //the parent's model and content that the last backward step read, for what the loop carries after the step
    private UMLModel lastLeftModel;
    private String lastLeftContent;

    public MethodTrackerWithLocalFilesImpl(String cloneURL, String startCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        super(cloneURL, startCommitId, filePath);
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
    }

    @Override
    public History<Method> track() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        Version startVersion = new VersionImpl(startCommitId, 0, 0, "");
        CommitModel startModel = getCommitModel(startCommitId);
        Set<String> startFileNames = Collections.singleton(filePath);
        Map<String, String> startFileContents = new LinkedHashMap<>();
        for(String rightFileName : startFileNames) {
            startFileContents.put(rightFileName, startModel.fileContentsCurrentOriginal.get(rightFileName));
        }
        UMLModel umlModel = GitHistoryRefactoringMinerImpl.createModel(startFileContents, startModel.repositoryDirectoriesCurrent);
        umlModel.setPartial(true);
        Method start = getMethod(umlModel, startVersion, changeHistory::isStartMethod);
        String startFilePath = start.getFilePath();
        if (start == null) {
            throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
        }
        changeHistory.get().addNode(start);

        changeHistory.addFirst(start);
        HashSet<String> analysedCommits = new HashSet<>();
        List<String> commits = null;
        String lastFileName = null;
        File jsonFile = null;
        while (!changeHistory.isEmpty()) {
            Method currentMethod = changeHistory.poll();
            if (currentMethod.isAdded() || currentMethod.getVersion().getId().equals("0")) {
                commits = null;
                continue;
            }
            final String currentMethodFilePath = currentMethod.getFilePath();
            if (commits == null || !currentMethodFilePath.equals(lastFileName)) {
                lastFileName = currentMethodFilePath;
                String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
                String className = startFilePath.substring(startFilePath.lastIndexOf("/") + 1);
                if(className.endsWith(".java"))
                    className = className.substring(0, className.length()-5);
                else if(className.endsWith(".kt"))
                    className = className.substring(0, className.length()-3);
                String jsonPath = System.getProperty("user.dir") + "/src/test/resources/method/" + repoName + "-" + className + "-" + changeHistory.getMethodName() + ".json";
                jsonFile = new File(jsonPath);
                commits = getCommits(currentMethod.getVersion().getId(), jsonFile);
                historyReport.gitLogCommandCallsPlusPlus();
                analysedCommits.clear();
            }
            if (analysedCommits.containsAll(commits))
                break;
            //the method's lines in the last version read, so that the commits that do not touch them are not parsed
            UntouchedMethodCheck.Carried carried = null;
            for (String commitId : commits) {
                if (analysedCommits.contains(commitId))
                    continue;
                //System.out.println("processing " + commitId);
                analysedCommits.add(commitId);
                
                if (carried != null) {
                    CommitModel lightCommitModel = getLightCommitModel(commitId, currentMethodFilePath);
                    UntouchedMethodCheck.Carried skipped = "0".equals(lightCommitModel.parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                            lightCommitModel.fileContentsCurrentOriginal.get(currentMethodFilePath), lightCommitModel.fileContentsBeforeOriginal.get(currentMethodFilePath));
                    if (skipped != null) {
                        //NO CHANGE, as backwardStep would find it
                        historyReport.analysedCommitsPlusPlus();
                        historyReport.step2PlusPlus();
                        carried = skipped;
                        continue;
                    }
                }
                MethodBackwardStep step = backwardStep(changeHistory, currentMethod, currentMethodFilePath, commitId, historyReport);
                if (step.getKind() == MethodBackwardStep.Kind.IN_OTHER_FOLDER_OF_NON_FIRST_PARENT) {
                    Method inMerge = Method.of(currentMethod.getUmlOperation(), new VersionImpl(commitId, 0, 0, ""));
                    SourceFolderMove move = sourceFolderMove(getLightCommitModel(commitId, currentMethodFilePath).parentCommitId, jsonFile, inMerge);
                    if (move != null)
                        move.addTo(changeHistory.get(), inMerge);
                }
                if (step.stops())
                    break;
                currentMethod = step.getCurrent();
                carried = UntouchedMethodCheck.carryAfter(step, currentMethodFilePath, carried, lastLeftModel, lastLeftContent);
            }
        }
        return new HistoryImpl<>(changeHistory.get().getCompleteGraph(), historyReport);
    }

    /** The file at the commit, or at its first parent, from the commit's light model; a model without classes when that version does not have it. */
    protected UMLModel lightModel(CommitModel lightCommitModel, String commitId, String filePath, boolean parent) throws Exception {
        UMLModel model = parent ? GitHistoryRefactoringMinerImpl.createModel(lightCommitModel.fileContentsBeforeOriginal, lightCommitModel.repositoryDirectoriesBefore)
                : GitHistoryRefactoringMinerImpl.createModel(lightCommitModel.fileContentsCurrentOriginal, lightCommitModel.repositoryDirectoriesCurrent);
        model.setPartial(true);
        return model;
    }

    /**
     * Backward tracking's step at one commit: looks up {@code currentMethod} in {@code commitId} and links it to its
     * versions in the commit's parent, recording the changes in {@code changeHistory}.
     */
    MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method currentMethod, String currentMethodFilePath, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception {
        CommitModel lightCommitModel = getLightCommitModel(commitId, currentMethodFilePath);
        String parentCommitId = lightCommitModel.parentCommitId;
        Version currentVersion = new VersionImpl(commitId, 0, 0, "");
        Version parentVersion = new VersionImpl(parentCommitId, 0, 0, "");

        Background<UMLModel> left = Background.start(() -> lightModel(lightCommitModel, commitId, currentMethodFilePath, true));
        UMLModel rightModel = lightModel(lightCommitModel, commitId, currentMethodFilePath, false);
        UMLModel leftModel = left.get();
        lastLeftModel = leftModel;
        lastLeftContent = lightCommitModel.fileContentsBeforeOriginal.get(currentMethodFilePath);
        Method rightMethod = getMethod(rightModel, currentVersion, currentMethod::equalIdentifierIgnoringVersion);
        if (rightMethod == null) {
            return MethodBackwardStep.goOn(MethodBackwardStep.Kind.ABSENT, currentMethod, null);
        }
        historyReport.analysedCommitsPlusPlus();
        if ("0".equals(parentCommitId)) {
            Method leftMethod = Method.of(rightMethod.getUmlOperation(), parentVersion);
            changeHistory.get().handleAdd(leftMethod, rightMethod, "Initial commit!");
            changeHistory.get().connectRelatedNodes();
            changeHistory.add(leftMethod);
            return MethodBackwardStep.stop(MethodBackwardStep.Kind.INITIAL_COMMIT, Collections.singleton(leftMethod));
        }

        //NO CHANGE
        Method leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndAnnotation);
        if (leftMethod != null) {
            if (leftMethod.getUmlOperation() instanceof UMLOperation && rightMethod.getUmlOperation() instanceof UMLOperation) {
                UMLOperation leftOperation = (UMLOperation)leftMethod.getUmlOperation();
                UMLOperation rightOperation = (UMLOperation)rightMethod.getUmlOperation();
                if (!leftOperation.getTypeParameters().equals(rightOperation.getTypeParameters())) {
                    changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.TYPE_PARAMETER_CHANGE));
                    changeHistory.get().connectRelatedNodes();
                    currentMethod = leftMethod;
                }
                if (!leftOperation.getAnnotations().equals(rightOperation.getAnnotations())) {
                    changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.ANNOTATION_CHANGE));
                    changeHistory.get().connectRelatedNodes();
                    currentMethod = leftMethod;
                }
            }
            historyReport.step2PlusPlus();
            return MethodBackwardStep.goOn(MethodBackwardStep.Kind.NO_CHANGE, currentMethod, leftMethod);
        }

        //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
        if (existsInNonFirstParent(commitId, rightMethod.getFilePath(), (model, version) -> getMethod(model, version, rightMethod::equalIdentifierIgnoringVersionAndAnnotation) != null)) {
            historyReport.step2PlusPlus();
            return MethodBackwardStep.goOn(MethodBackwardStep.Kind.IN_NON_FIRST_PARENT, currentMethod, null);
        }

        //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
        Set<Method> inOtherFolder = new HashSet<>();
        if (existsInOtherFolderOfNonFirstParent(commitId, rightMethod, (model, version) -> {
            Method method = SourceFolderMove.follow(changeHistory, model, version, rightMethod);
            return method != null && inOtherFolder.add(method);
        })) {
            historyReport.step3PlusPlus();
            return MethodBackwardStep.stop(MethodBackwardStep.Kind.IN_OTHER_FOLDER_OF_NON_FIRST_PARENT, inOtherFolder);
        }

        //CHANGE BODY OR DOCUMENT
        leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndDocumentAndBody);

        if (leftMethod != null) {
            if (!leftMethod.equalBody(rightMethod))
                changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.BODY_CHANGE));
            if (!leftMethod.equalDocuments(rightMethod))
                changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.DOCUMENTATION_CHANGE));
            if (leftMethod.getUmlOperation() instanceof UMLOperation && rightMethod.getUmlOperation() instanceof UMLOperation) {
                UMLOperation leftOperation = (UMLOperation)leftMethod.getUmlOperation();
                UMLOperation rightOperation = (UMLOperation)rightMethod.getUmlOperation();
                if (!leftOperation.getTypeParameters().equals(rightOperation.getTypeParameters())) {
                    changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.TYPE_PARAMETER_CHANGE));
                }
                if (!leftOperation.getAnnotations().equals(rightOperation.getAnnotations())) {
                    changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.ANNOTATION_CHANGE));
                }
            }
            changeHistory.get().connectRelatedNodes();
            currentMethod = leftMethod;
            historyReport.step3PlusPlus();
            return MethodBackwardStep.goOn(MethodBackwardStep.Kind.BODY_OR_DOCUMENTATION_CHANGE, currentMethod, leftMethod);
        }

        //Local Refactoring
        UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
        {
            List<Refactoring> refactorings = MovedAnnotations.refactorings(umlModelDiffLocal);
            Set<Method> leftSideMethods = changeHistory.analyseMethodRefactorings(refactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion);
            boolean refactored = !leftSideMethods.isEmpty();
            if (refactored) {
                leftSideMethods.forEach(changeHistory::addFirst);
                historyReport.step4PlusPlus();
                return MethodBackwardStep.stop(MethodBackwardStep.Kind.REFACTORED, leftSideMethods);
            }
        }
        //All refactorings
        {
            CommitModel commitModel = getCommitModel(commitId);
            if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                Set<Method> methodContainerChanged = null;
                boolean containerChanged = false;
                boolean found = false;
                for (MoveSourceFolderRefactoring moveSourceFolderRefactoring : commitModel.moveSourceFolderRefactorings) {
                    if (found)
                        break;
                    for (Map.Entry<String, String> identicalPath : moveSourceFolderRefactoring.getIdenticalFilePaths().entrySet()) {
                        if (identicalPath.getValue().equals(currentMethodFilePath)) {
                            String leftSideFileName = identicalPath.getKey();

                            UMLModel leftSideUMLModel = GitHistoryRefactoringMinerImpl.createModel(commitModel.fileContentsBeforeOriginal.entrySet().stream().filter(map -> map.getKey().equals(leftSideFileName)).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)), commitModel.repositoryDirectoriesBefore);
                            UMLClass originalClass = null;
                            for(UMLClass leftSideClass : leftSideUMLModel.getClassList()){
                                if(leftSideClass.getName().equals(currentMethod.getUmlOperation().getClassName())){
                                    originalClass = leftSideClass;
                                    break;
                                }
                            }
                            UMLModel rightSideUMLModel = GitHistoryRefactoringMinerImpl.createModel(commitModel.fileContentsCurrentOriginal.entrySet().stream().filter(map -> map.getKey().equals(currentMethodFilePath)).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)), commitModel.repositoryDirectoriesCurrent);
                            UMLClass movedClass = null;
                            for(UMLClass rightSideClass : rightSideUMLModel.getClassList()){
                                if(rightSideClass.getName().equals(currentMethod.getUmlOperation().getClassName())){
                                    movedClass = rightSideClass;
                                    break;
                                }
                            }
                            moveSourceFolderRefactoring.getMovedClassesToAnotherSourceFolder().add(new MovedClassToAnotherSourceFolder(originalClass, movedClass, identicalPath.getKey(), identicalPath.getValue()));
                            methodContainerChanged = changeHistory.isMethodContainerChanged(null, Collections.singletonList(moveSourceFolderRefactoring), currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, Collections.emptyList());
                            containerChanged = !methodContainerChanged.isEmpty();
                            found = true;
                            break;
                        }
                    }
                }
                if (containerChanged) {
                    methodContainerChanged.forEach(changeHistory::addFirst);
                    historyReport.step5PlusPlus();
                    return MethodBackwardStep.stop(MethodBackwardStep.Kind.REFACTORED, methodContainerChanged);
                }
            }
            if (!commitModel.renamedModuleRefactorings.isEmpty()) {
                Set<Method> methodContainerChanged = changeHistory.isMethodContainerChanged(null, commitModel.renamedModuleRefactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, Collections.emptyList());
                if (!methodContainerChanged.isEmpty()) {
                    methodContainerChanged.forEach(changeHistory::addFirst);
                    historyReport.step5PlusPlus();
                    return MethodBackwardStep.stop(MethodBackwardStep.Kind.REFACTORED, methodContainerChanged);
                }
            }
            {
                Set<String> fileNames = getRightSideFileNames(currentMethod, commitModel, umlModelDiffLocal);
                Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, currentMethodFilePath, fileNames::contains, false);
                UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                Set<Refactoring> moveRenameClassRefactorings = umlModelDiffAll.getMoveRenameClassRefactorings();
                Set<Method> methodContainerChanged = changeHistory.isMethodContainerChanged(umlModelDiffAll, moveRenameClassRefactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffAll));
                if (!methodContainerChanged.isEmpty()) {
                    UMLClassBaseDiff classDiff = umlModelDiffAll.getUMLClassDiff(rightMethod.getUmlOperation().getClassName());
                    if (classDiff != null) {
                        List<Refactoring> classLevelRefactorings = MovedAnnotations.refactorings(classDiff);
                        changeHistory.analyseMethodRefactorings(classLevelRefactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion);
                    }
                    Set<Method> leftMethods = new HashSet<>();
                    leftMethods.addAll(methodContainerChanged);
                    leftMethods.forEach(changeHistory::addFirst);
                    historyReport.step5PlusPlus();
                    return MethodBackwardStep.stop(MethodBackwardStep.Kind.REFACTORED, leftMethods);
                }

                List<Refactoring> refactorings = MovedAnnotations.refactorings(umlModelDiffAll);
                boolean flag = false;
                for (Refactoring refactoring : refactorings) {
                    if (RefactoringType.MOVE_AND_RENAME_OPERATION.equals(refactoring.getRefactoringType()) || RefactoringType.MOVE_OPERATION.equals(refactoring.getRefactoringType())) {
                        MoveOperationRefactoring moveOperationRefactoring = (MoveOperationRefactoring) refactoring;
                        Method movedOperation = Method.of(moveOperationRefactoring.getMovedOperation(), currentVersion);
                        if (rightMethod.equalIdentifierIgnoringVersion(movedOperation)) {
                            fileNames.add(moveOperationRefactoring.getOriginalOperation().getLocationInfo().getFilePath());
                            flag = true;
                        }
                    }
                }
                if (flag) {
                    umlModelPairAll = getUMLModelPair(commitModel, currentMethodFilePath, fileNames::contains, false);
                    umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());
                    refactorings = MovedAnnotations.refactorings(umlModelDiffAll);
                }

                methodContainerChanged = changeHistory.isMethodContainerChanged(umlModelDiffAll, refactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffAll));
                boolean containerChanged = !methodContainerChanged.isEmpty();

                Set<Method> methodRefactored = changeHistory.analyseMethodRefactorings(refactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion);
                boolean refactored = !methodRefactored.isEmpty();

                if (containerChanged || refactored) {
                    Set<Method> leftMethods = new HashSet<>();
                    leftMethods.addAll(methodContainerChanged);
                    leftMethods.addAll(methodRefactored);
                    leftMethods.forEach(changeHistory::addFirst);
                    historyReport.step5PlusPlus();
                    return MethodBackwardStep.stop(MethodBackwardStep.Kind.REFACTORED, leftMethods);
                }

                if (changeHistory.isMethodAdded(umlModelDiffAll, rightMethod.getUmlOperation().getLocationInfo().getSourceFolder(), rightMethod.getUmlOperation().getClassName(), currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, getAllClassesDiff(umlModelDiffAll))) {
                    historyReport.step5PlusPlus();
                    return MethodBackwardStep.stop(MethodBackwardStep.Kind.ADDED, Collections.emptySet());
                }
            }
        }
        return MethodBackwardStep.goOn(MethodBackwardStep.Kind.UNRESOLVED, currentMethod, null);
    }
}
