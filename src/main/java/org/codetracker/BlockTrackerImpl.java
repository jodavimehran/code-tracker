package org.codetracker;

import gr.uom.java.xmi.*;
import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.decomposition.*;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.BlockTracker;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.element.Block;
import org.codetracker.element.Method;
import org.codetracker.util.Background;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringType;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class BlockTrackerImpl extends BaseTracker implements BlockTracker {
    private final BlockTrackerChangeHistory changeHistory;
    private final int blameLineNumber;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    public BlockTrackerImpl(Repository repository, String startCommitId, String filePath,
                            String methodName, int methodDeclarationLineNumber,
                            CodeElementType blockType, int blockStartLineNumber, int blockEndLineNumber, int blameLineNumber) {
        super(repository, startCommitId, filePath);
        this.changeHistory = new BlockTrackerChangeHistory(methodName, methodDeclarationLineNumber, blockType, blockStartLineNumber, blockEndLineNumber);
        this.blameLineNumber = blameLineNumber;
    }

    @Override
    public History<Block> track() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Method startMethod = getMethod(umlModel, startVersion, changeHistory::isStartMethod);
            if (startMethod == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
            }
            Block startBlock = startMethod.findBlock(changeHistory::isStartBlock);
            if (startBlock == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getBlockType().getName(), changeHistory.getBlockStartLineNumber());
            }
            changeHistory.get().addNode(startBlock);

            changeHistory.addFirst(startBlock);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            //what the last step read of the parent
            UMLModel lastLeftModel = null;
            String lastParentCommitId = null;
            String lastPath = null;
            while (!changeHistory.isEmpty()) {
                Block currentBlock = changeHistory.poll();
                if (currentBlock.isAdded()) {
                    commits = null;
                    continue;
                }
                final String currentMethodFilePath = currentBlock.getFilePath();
                if (commits == null || !currentBlock.getFilePath().equals(lastFileName)) {
                    lastFileName = currentBlock.getFilePath();
                    commits = getCommits(repository, currentBlock.getVersion().getId(), currentBlock.getFilePath(), git);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (analysedCommits.containsAll(commits))
                    break;
                //the lines of the block's method in the last version read, so that the commits that do not touch them are not parsed;
                //after a change, the last step read the version of the block that it queued
                UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentBlock.getVersion().getId()) && lastPath.equals(currentMethodFilePath) ?
                        UntouchedMethodCheck.carry(Method.of(currentBlock.getOperation(), currentBlock.getVersion()), lastLeftModel, untouchedMethodCheck.content(repository, lastParentCommitId, lastPath)) : null;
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
                                untouchedMethodCheck.content(repository, commitId, currentMethodFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentMethodFilePath));
                        if (skipped != null) {
                            //NO CHANGE, as the step would find it
                            historyReport.analysedCommitsPlusPlus();
                            historyReport.step2PlusPlus();
                            carried = skipped;
                            continue;
                        }
                    }
                    Method currentMethod = Method.of(currentBlock.getOperation(), currentVersion);
                    //most steps need both versions
                    Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentMethodFilePath)));
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentMethodFilePath));
                    Method rightMethod = getMethod(rightModel, currentVersion, currentMethod::equalIdentifierIgnoringVersion);
                    if (rightMethod == null) {
                        continue;
                    }
                    String rightMethodClassName = rightMethod.getUmlOperation().getClassName();
                    String rightMethodSourceFolder = rightMethod.getUmlOperation().getLocationInfo().getSourceFolder();
                    Block rightBlock = rightMethod.findBlock(currentBlock::equalIdentifierIgnoringVersion);
                    if (rightBlock == null) {
                        continue;
                    }
                    Predicate<Method> equalMethod = rightMethod::equalIdentifierIgnoringVersion;
                    Predicate<Block> equalBlock = rightBlock::equalIdentifierIgnoringVersion;
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Method leftMethod = Method.of(rightMethod.getUmlOperation(), parentVersion);
                        Block leftBlock = Block.of(rightBlock.getComposite(), leftMethod);
                        changeHistory.get().handleAdd(leftBlock, rightBlock, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftBlock);
                        break;
                    }
                    UMLModel leftModel = left.get();
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(currentMethod.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    lastLeftModel = leftModel;
                    lastParentCommitId = parentCommitId;
                    lastPath = currentMethodFilePath;
                    //NO CHANGE
                    Method leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersion);
                    if (leftMethod != null) {
                        historyReport.step2PlusPlus();
                        carried = leftMethod.getFilePath().equals(currentMethodFilePath) ?
                                UntouchedMethodCheck.carry(leftMethod, leftModel, untouchedMethodCheck.content(repository, parentCommitId, currentMethodFilePath)) : null;
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightMethod.getFilePath(), (model, version) -> getMethod(model, version, rightMethod::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }
                    carried = null;
                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightMethod, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightMethod, rightBlock) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //STATEMENT WITHOUT CHANGE ONLY IN A NON-FIRST PARENT OF A MERGE COMMIT
                    final UMLModel firstParentModel = leftModel;
                    if (existsInNonFirstParent(commitId, rightMethod.getFilePath(), (model, version) -> changeHistory.checkUnchangedOnlyInNonFirstParent(firstParentModel, parentVersion, model, version, rightModel, rightMethod, rightBlock))) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //CHANGE BODY OR DOCUMENT
                    leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndDocumentAndBody);
                    //check if there is another method in leftModel with identical bodyHashCode to the rightMethod
                    boolean otherExactMatchFound = false;
                    if (leftMethod != null) {
                        for (UMLClass leftClass : leftModel.getClassList()) {
                            for (UMLOperation leftOperation : leftClass.getOperations()) {
                                if (leftOperation.getBodyHashCode() == rightMethod.getUmlOperation().getBodyHashCode() && !leftOperation.equals(leftMethod.getUmlOperation())) {
                                    otherExactMatchFound = true;
                                    break;
                                }
                            }
                            if(otherExactMatchFound) {
                                break;
                            }
                        }
                    }
                    if (leftMethod != null && !otherExactMatchFound) {
                        VariableDeclarationContainer leftOperation = leftMethod.getUmlOperation();
                        VariableDeclarationContainer rightOperation = rightMethod.getUmlOperation();
                        UMLOperationBodyMapper bodyMapper = null;
                        if (leftOperation instanceof UMLOperation && rightOperation instanceof UMLOperation) {
                            UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(leftModel, rightModel, leftOperation, rightOperation);
                            bodyMapper = new UMLOperationBodyMapper((UMLOperation) leftOperation, (UMLOperation) rightOperation, lightweightClassDiff);
                            if (containsCallToExtractedMethod(bodyMapper, bodyMapper.getClassDiff())) {
                                bodyMapper = null;
                            }
                        }
                        else if (leftOperation instanceof UMLInitializer && rightOperation instanceof UMLInitializer) {
                            UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(leftModel, rightModel, leftOperation, rightOperation);
                            bodyMapper = new UMLOperationBodyMapper((UMLInitializer) leftOperation, (UMLInitializer) rightOperation, lightweightClassDiff);
                            if (containsCallToExtractedMethod(bodyMapper, bodyMapper.getClassDiff())) {
                                bodyMapper = null;
                            }
                        }
                        if (changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, bodyMapper)) {
                            historyReport.step3PlusPlus();
                            break;
                        }
                    }
                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
                    {
                        //Local Refactoring
                        List<Refactoring> refactorings = umlModelDiffLocal.getRefactorings();
                        boolean found = changeHistory.isMergeMultiMapping(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, findBodyMapper(umlModelDiffLocal, rightMethod, currentVersion, parentVersion));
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
                                if (ref.getIdenticalFilePaths().containsValue(currentBlock.getFilePath())) {
                                    for (Map.Entry<String, String> entry : ref.getIdenticalFilePaths().entrySet()) {
                                        if (entry.getValue().equals(currentBlock.getFilePath())) {
                                            leftFilePath = entry.getKey();
                                            break;
                                        }
                                    }
                                    if (leftFilePath != null) {
                                        break;
                                    }
                                }
                            }
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, currentMethod.getFilePath(), s -> true, true);
                            if (leftFilePath != null) {
                                boolean found = false;
                                for (UMLClass umlClass : umlModelPairPartial.getLeft().getClassList()) {
                                    if (umlClass.getSourceFile().equals(leftFilePath)) {
                                        for (UMLOperation operation : umlClass.getOperations()) {
                                            if (operation.equals(rightMethod.getUmlOperation())) {
                                                VariableDeclarationContainer rightOperation = rightMethod.getUmlOperation();
                                                UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(umlModelPairPartial.getLeft(), umlModelPairPartial.getRight(), operation, rightOperation);
                                                UMLOperationBodyMapper bodyMapper = new UMLOperationBodyMapper(operation, (UMLOperation) rightOperation, lightweightClassDiff);
                                                found = changeHistory.isMatched(bodyMapper, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                                                if (found) {
                                                    break;
                                                }
                                            }
                                        }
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

                                boolean found;
                                UMLOperationBodyMapper bodyMapper = findBodyMapper(umlModelDiffPartial, rightMethod, currentVersion, parentVersion);
                                found = changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, bodyMapper);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                        }
                        {
                            Set<String> fileNames = getRightSideFileNames(currentMethod, commitModel, umlModelDiffLocal);
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, currentMethod.getFilePath(), fileNames::contains, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            Set<Refactoring> moveRenameClassRefactorings = umlModelDiffAll.getMoveRenameClassRefactorings();
                            UMLClassBaseDiff classDiff = umlModelDiffAll.getUMLClassDiff(rightMethodClassName);
                            if (classDiff != null) {
                                List<Refactoring> classLevelRefactorings = classDiff.getRefactorings();
                                boolean found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, classLevelRefactorings);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.isBlockRefactored(classLevelRefactorings, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, classLevelRefactorings);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.checkClassDiffForBlockChange(currentVersion, parentVersion, equalMethod, equalBlock, classDiff);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                            List<Refactoring> refactorings = umlModelDiffAll.getRefactorings();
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
                                umlModelPairAll = getUMLModelPair(commitModel, currentMethod.getFilePath(), fileNames::contains, false);
                                umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());
                                refactorings = umlModelDiffAll.getRefactorings();
                            }

                            boolean found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }

                            found = changeHistory.isBlockRefactored(refactorings, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }

                            found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }


                            UMLAbstractClassDiff umlClassDiff = getUMLClassDiff(umlModelDiffAll, rightMethodSourceFolder, rightMethodClassName);
                            if (umlClassDiff != null) {
                                found = changeHistory.checkClassDiffForBlockChange(currentVersion, parentVersion, equalMethod, equalBlock, umlClassDiff);

                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }

                            if (isMethodAdded(umlModelDiffAll, rightMethod.getUmlOperation().getLocationInfo().getSourceFolder(), rightMethod.getUmlOperation().getClassName(), rightMethod::equalIdentifierIgnoringVersion, method -> {
                            }, currentVersion)) {
                                Block blockBefore = Block.of(rightBlock.getComposite(), rightBlock.getOperation(), parentVersion);
                                changeHistory.get().handleAdd(blockBefore, rightBlock, "added with method");
                                changeHistory.add(blockBefore);
                                changeHistory.get().connectRelatedNodes();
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

    public History.HistoryInfo<Block> blame() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Method startMethod = getMethod(umlModel, startVersion, changeHistory::isStartMethod);
            if (startMethod == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
            }
            Block startBlock = startMethod.findBlock(changeHistory::isStartBlock);
            if (startBlock == null) {
                throw new CodeElementNotFoundException(filePath, changeHistory.getBlockType().getName(), changeHistory.getBlockStartLineNumber());
            }
            startBlock.checkClosingBracket(blameLineNumber);
            startBlock.checkElseBlockStart(blameLineNumber);
            startBlock.checkElseBlockEnd(blameLineNumber);
            changeHistory.get().addNode(startBlock);

            changeHistory.addFirst(startBlock);
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            while (!changeHistory.isEmpty()) {
                History.HistoryInfo<Block> blame = changeHistory.blameReturn(startBlock);
                if (blame != null) return blame;
                Block currentBlock = changeHistory.poll();
                if (currentBlock.isAdded()) {
                    commits = null;
                    continue;
                }
                if (commits == null || !currentBlock.getFilePath().equals(lastFileName)) {
                    lastFileName = currentBlock.getFilePath();
                    commits = getCommits(repository, currentBlock.getVersion().getId(), currentBlock.getFilePath(), git);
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
                    Method currentMethod = Method.of(currentBlock.getOperation(), currentVersion);
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentMethod.getFilePath()));
                    Method rightMethod = getMethod(rightModel, currentVersion, currentMethod::equalIdentifierIgnoringVersion);
                    if (rightMethod == null) {
                        continue;
                    }
                    String rightMethodClassName = rightMethod.getUmlOperation().getClassName();
                    String rightMethodSourceFolder = rightMethod.getUmlOperation().getLocationInfo().getSourceFolder();
                    Block rightBlock = rightMethod.findBlock(currentBlock::equalIdentifierIgnoringVersion);
                    if (rightBlock == null) {
                        continue;
                    }
                    Predicate<Method> equalMethod = rightMethod::equalIdentifierIgnoringVersion;
                    Predicate<Block> equalBlock = rightBlock::equalIdentifierIgnoringVersion;
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Method leftMethod = Method.of(rightMethod.getUmlOperation(), parentVersion);
                        Block leftBlock = Block.of(rightBlock.getComposite(), leftMethod);
                        changeHistory.get().handleAdd(leftBlock, rightBlock, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftBlock);
                        break;
                    }
                    UMLModel leftModel = getUMLModel(parentCommitId, Collections.singleton(currentMethod.getFilePath()));
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(currentMethod.getFilePath());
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
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightMethod, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightMethod, rightBlock) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //STATEMENT WITHOUT CHANGE ONLY IN A NON-FIRST PARENT OF A MERGE COMMIT
                    final UMLModel firstParentModel = leftModel;
                    if (existsInNonFirstParent(commitId, rightMethod.getFilePath(), (model, version) -> changeHistory.checkUnchangedOnlyInNonFirstParent(firstParentModel, parentVersion, model, version, rightModel, rightMethod, rightBlock))) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    //CHANGE BODY OR DOCUMENT
                    leftMethod = getMethod(leftModel, parentVersion, rightMethod::equalIdentifierIgnoringVersionAndDocumentAndBody);
                    //check if there is another method in leftModel with identical bodyHashCode to the rightMethod
                    boolean otherExactMatchFound = false;
                    if (leftMethod != null) {
                        for (UMLClass leftClass : leftModel.getClassList()) {
                            for (UMLOperation leftOperation : leftClass.getOperations()) {
                                if (leftOperation.getBodyHashCode() == rightMethod.getUmlOperation().getBodyHashCode() && !leftOperation.equals(leftMethod.getUmlOperation())) {
                                    otherExactMatchFound = true;
                                    break;
                                }
                            }
                            if(otherExactMatchFound) {
                                break;
                            }
                        }
                    }
                    if (leftMethod != null && !otherExactMatchFound) {
                        VariableDeclarationContainer leftOperation = leftMethod.getUmlOperation();
                        VariableDeclarationContainer rightOperation = rightMethod.getUmlOperation();
                        UMLOperationBodyMapper bodyMapper = null;
                        if (leftOperation instanceof UMLOperation && rightOperation instanceof UMLOperation) {
                            UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(leftModel, rightModel, leftOperation, rightOperation);
                            bodyMapper = new UMLOperationBodyMapper((UMLOperation) leftOperation, (UMLOperation) rightOperation, lightweightClassDiff);
                            if (containsCallToExtractedMethod(bodyMapper, bodyMapper.getClassDiff())) {
                                bodyMapper = null;
                            }
                        }
                        else if (leftOperation instanceof UMLInitializer && rightOperation instanceof UMLInitializer) {
                            UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(leftModel, rightModel, leftOperation, rightOperation);
                            bodyMapper = new UMLOperationBodyMapper((UMLInitializer) leftOperation, (UMLInitializer) rightOperation, lightweightClassDiff);
                            if (containsCallToExtractedMethod(bodyMapper, bodyMapper.getClassDiff())) {
                                bodyMapper = null;
                            }
                        }
                        if (changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, bodyMapper)) {
                            historyReport.step3PlusPlus();
                            break;
                        }
                    }
                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
                    {
                        //Local Refactoring
                        List<Refactoring> refactorings = umlModelDiffLocal.getRefactorings();
                        boolean found = changeHistory.isMergeMultiMapping(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                        if (found) {
                            historyReport.step4PlusPlus();
                            break;
                        }
                        found = changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, findBodyMapper(umlModelDiffLocal, rightMethod, currentVersion, parentVersion));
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
                                if (ref.getIdenticalFilePaths().containsValue(currentBlock.getFilePath())) {
                                    for (Map.Entry<String, String> entry : ref.getIdenticalFilePaths().entrySet()) {
                                        if (entry.getValue().equals(currentBlock.getFilePath())) {
                                            leftFilePath = entry.getKey();
                                            break;
                                        }
                                    }
                                    if (leftFilePath != null) {
                                        break;
                                    }
                                }
                            }
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, currentMethod.getFilePath(), s -> true, true);
                            if (leftFilePath != null) {
                                boolean found = false;
                                for (UMLClass umlClass : umlModelPairPartial.getLeft().getClassList()) {
                                    if (umlClass.getSourceFile().equals(leftFilePath)) {
                                        for (UMLOperation operation : umlClass.getOperations()) {
                                            if (operation.equals(rightMethod.getUmlOperation())) {
                                                VariableDeclarationContainer rightOperation = rightMethod.getUmlOperation();
                                                UMLClassBaseDiff lightweightClassDiff = lightweightClassDiff(umlModelPairPartial.getLeft(), umlModelPairPartial.getRight(), operation, rightOperation);
                                                UMLOperationBodyMapper bodyMapper = new UMLOperationBodyMapper(operation, (UMLOperation) rightOperation, lightweightClassDiff);
                                                found = changeHistory.isMatched(bodyMapper, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                                                if (found) {
                                                    break;
                                                }
                                            }
                                        }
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

                                boolean found;
                                UMLOperationBodyMapper bodyMapper = findBodyMapper(umlModelDiffPartial, rightMethod, currentVersion, parentVersion);
                                found = changeHistory.checkBodyOfMatchedOperations(currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion, bodyMapper);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                        }
                        {
                            Set<String> fileNames = getRightSideFileNames(currentMethod, commitModel, umlModelDiffLocal);
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, currentMethod.getFilePath(), fileNames::contains, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            Set<Refactoring> moveRenameClassRefactorings = umlModelDiffAll.getMoveRenameClassRefactorings();
                            UMLClassBaseDiff classDiff = umlModelDiffAll.getUMLClassDiff(rightMethodClassName);
                            if (classDiff != null) {
                                List<Refactoring> classLevelRefactorings = classDiff.getRefactorings();
                                boolean found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, classLevelRefactorings);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.isBlockRefactored(classLevelRefactorings, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, classLevelRefactorings);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }

                                found = changeHistory.checkClassDiffForBlockChange(currentVersion, parentVersion, equalMethod, equalBlock, classDiff);
                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }
                            List<Refactoring> refactorings = umlModelDiffAll.getRefactorings();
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
                                umlModelPairAll = getUMLModelPair(commitModel, currentMethod.getFilePath(), fileNames::contains, false);
                                umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());
                                refactorings = umlModelDiffAll.getRefactorings();
                            }

                            boolean found = changeHistory.checkForExtractionOrInline(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }

                            found = changeHistory.isBlockRefactored(refactorings, currentVersion, parentVersion, rightBlock::equalIdentifierIgnoringVersion);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }

                            found = changeHistory.checkRefactoredMethod(currentVersion, parentVersion, equalMethod, rightBlock, refactorings);
                            if (found) {
                                historyReport.step5PlusPlus();
                                break;
                            }


                            UMLAbstractClassDiff umlClassDiff = getUMLClassDiff(umlModelDiffAll, rightMethodSourceFolder, rightMethodClassName);
                            if (umlClassDiff != null) {
                                found = changeHistory.checkClassDiffForBlockChange(currentVersion, parentVersion, equalMethod, equalBlock, umlClassDiff);

                                if (found) {
                                    historyReport.step5PlusPlus();
                                    break;
                                }
                            }

                            if (isMethodAdded(umlModelDiffAll, rightMethod.getUmlOperation().getLocationInfo().getSourceFolder(), rightMethod.getUmlOperation().getClassName(), rightMethod::equalIdentifierIgnoringVersion, method -> {
                            }, currentVersion)) {
                                Block blockBefore = Block.of(rightBlock.getComposite(), rightBlock.getOperation(), parentVersion);
                                changeHistory.get().handleAdd(blockBefore, rightBlock, "added with method");
                                changeHistory.add(blockBefore);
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
