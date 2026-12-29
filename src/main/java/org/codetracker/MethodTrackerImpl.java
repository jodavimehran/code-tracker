package org.codetracker;

import gr.uom.java.xmi.*;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.api.Version;
import org.codetracker.change.Change;
import org.codetracker.change.ChangeFactory;
import org.codetracker.element.Method;
import org.codetracker.util.Background;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringType;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;
import java.util.*;
import java.util.stream.Collectors;

public class MethodTrackerImpl extends BaseTracker implements MethodTracker {
    private final MethodTrackerChangeHistory changeHistory;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();
    //the parent's model that the last backward step read, for what the track loop carries after the step
    private UMLModel lastLeftModel;

    public MethodTrackerImpl(Repository repository, String startCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        super(repository, startCommitId, filePath);
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
    }

    @Override
    public History<Method> track() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Method start = getMethod(umlModel, startVersion, changeHistory::isStartMethod);
            if (start == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
            }
            changeHistory.get().addNode(start);

            changeHistory.addFirst(start);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            while (!changeHistory.isEmpty()) {
                Method currentMethod = changeHistory.poll();
                if (currentMethod.isAdded() || currentMethod.getVersion().getId().equals("0")) {
                    commits = null;
                    continue;
                }
                final String currentMethodFilePath = currentMethod.getFilePath();
                if (commits == null || !currentMethodFilePath.equals(lastFileName)) {
                    lastFileName = currentMethodFilePath;
                    commits = getCommits(repository, currentMethod.getVersion().getId(), lastFileName, git);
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
                        String parentCommitId = gitRepository.getParentId(commitId);
                        UntouchedMethodCheck.Carried skipped = "0".equals(parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                                untouchedMethodCheck.content(repository, commitId, currentMethodFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentMethodFilePath));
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
                        Method inMerge = Method.of(currentMethod.getUmlOperation(), gitRepository.getVersion(commitId));
                        SourceFolderMove move = sourceFolderMove(getCommits(repository, gitRepository.getParentId(commitId), currentMethodFilePath, git), inMerge);
                        if (move != null)
                            move.addTo(changeHistory.get(), inMerge);
                    }
                    if (step.stops())
                        break;
                    currentMethod = step.getCurrent();
                    boolean readsParent = step.getKind() == MethodBackwardStep.Kind.NO_CHANGE || step.getKind() == MethodBackwardStep.Kind.BODY_OR_DOCUMENTATION_CHANGE;
                    String leftContent = readsParent ? untouchedMethodCheck.content(repository, gitRepository.getParentId(commitId), currentMethodFilePath) : null;
                    carried = UntouchedMethodCheck.carryAfter(step, currentMethodFilePath, carried, lastLeftModel, leftContent);
                }
            }
            return new HistoryImpl<>(changeHistory.get().getCompleteGraph(), historyReport);
        }
    }

    /**
     * Backward tracking's step at one commit: looks up {@code currentMethod} in {@code commitId} and links it to its
     * versions in the commit's parent, recording the changes in {@code changeHistory}.
     */
    MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method currentMethod, String currentMethodFilePath, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception {
        Version currentVersion = gitRepository.getVersion(commitId);
        String parentCommitId = gitRepository.getParentId(commitId);
        Version parentVersion = gitRepository.getVersion(parentCommitId);

        //most steps need both versions
        Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentMethodFilePath)));
        UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentMethodFilePath));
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
        UMLModel leftModel = left.get();
        if(leftModel.getClassList().isEmpty()) {
            Set<String> filePathsBefore = new LinkedHashSet<String>();
            Set<String> filePathsCurrent = new LinkedHashSet<String>();
            Map<String, String> renamedFilesHint = new HashMap<String, String>();
            populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
            String noExtension = FilenameUtils.removeExtension(currentMethodFilePath);
            Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
            if(matchingNames.size() > 0) {
                leftModel = getUMLModel(parentCommitId, matchingNames);
            }
        }
        lastLeftModel = leftModel;

        //NO CHANGE
        Method leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndAnnotation);
        if (leftMethod != null) {
            /*
            UMLJavadoc leftJavadoc = leftMethod.getUmlOperation().getJavadoc();
            UMLJavadoc rightJavadoc = rightMethod.getUmlOperation().getJavadoc();
            if (leftJavadoc != null && rightJavadoc != null && !leftJavadoc.getFullText().equals(rightJavadoc.getFullText())) {
                changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.DOCUMENTATION_CHANGE));
                changeHistory.get().connectRelatedNodes();
                currentMethod = leftMethod;
            }
            */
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
            /*
            UMLJavadoc leftJavadoc = leftMethod.getUmlOperation().getJavadoc();
            UMLJavadoc rightJavadoc = rightMethod.getUmlOperation().getJavadoc();
            if (leftJavadoc != null && rightJavadoc != null && !leftJavadoc.getFullText().equals(rightJavadoc.getFullText())) {
                changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.DOCUMENTATION_CHANGE));
            }
            */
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

    public History.HistoryInfo<Method> blame() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Method start = getMethod(umlModel, startVersion, changeHistory::isStartMethod);
            if (start == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
            }
            start.checkClosingBracket(changeHistory.getMethodDeclarationLineNumber());
            changeHistory.get().addNode(start);

            changeHistory.addFirst(start);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            while (!changeHistory.isEmpty()) {
                History.HistoryInfo<Method> blame = changeHistory.blameReturn(start);
                if (blame != null) return blame;
                Method currentMethod = changeHistory.poll();
                if (currentMethod.isAdded() || currentMethod.getVersion().getId().equals("0")) {
                    commits = null;
                    continue;
                }
                final String currentMethodFilePath = currentMethod.getFilePath();
                if (commits == null || !currentMethodFilePath.equals(lastFileName)) {
                    lastFileName = currentMethodFilePath;
                    commits = getCommits(repository, currentMethod.getVersion().getId(), lastFileName, git);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (analysedCommits.containsAll(commits))
                    break;
                for (String commitId : commits) {
                    if (analysedCommits.contains(commitId))
                        continue;
                    //System.out.println("processing " + commitId);
                    analysedCommits.add(commitId);

                    Version currentVersion = gitRepository.getVersion(commitId);
                    String parentCommitId = gitRepository.getParentId(commitId);
                    Version parentVersion = gitRepository.getVersion(parentCommitId);


                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentMethodFilePath));
                    Method rightMethod = getMethod(rightModel, currentVersion, currentMethod::equalIdentifierIgnoringVersion);
                    if (rightMethod == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Method leftMethod = Method.of(rightMethod.getUmlOperation(), parentVersion);
                        changeHistory.get().handleAdd(leftMethod, rightMethod, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftMethod);
                        break;
                    }
                    UMLModel leftModel = getUMLModel(parentCommitId, Collections.singleton(currentMethodFilePath));
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(currentMethodFilePath);
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }

                    //NO CHANGE
                    Method leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersion);
                    if (leftMethod != null) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightMethod.getFilePath(), (model, version) -> getMethod(model, version, rightMethod::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightMethod, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightMethod) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }

                    //CHANGE BODY OR DOCUMENT
                    leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndDocumentAndBody);

                    if (leftMethod != null) {
                        if (!leftMethod.equalBody(rightMethod))
                            changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.BODY_CHANGE));
                        if (!leftMethod.equalDocuments(rightMethod))
                            changeHistory.get().addChange(leftMethod, rightMethod, ChangeFactory.forMethod(Change.Type.DOCUMENTATION_CHANGE));
                        changeHistory.get().connectRelatedNodes();
                        currentMethod = leftMethod;
                        historyReport.step3PlusPlus();
                        continue;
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
                            break;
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
                                break;
                            }
                        }
                        if (!commitModel.renamedModuleRefactorings.isEmpty()) {
                            Set<Method> methodContainerChanged = changeHistory.isMethodContainerChanged(null, commitModel.renamedModuleRefactorings, currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, Collections.emptyList());
                            if (!methodContainerChanged.isEmpty()) {
                                methodContainerChanged.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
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
                                break;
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
                                break;
                            }

                            if (changeHistory.isMethodAdded(umlModelDiffAll, rightMethod.getUmlOperation().getLocationInfo().getSourceFolder(), rightMethod.getUmlOperation().getClassName(), currentVersion, parentVersion, rightMethod::equalIdentifierIgnoringVersion, getAllClassesDiff(umlModelDiffAll))) {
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
