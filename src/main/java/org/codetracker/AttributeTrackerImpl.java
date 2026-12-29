package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.AttributeTracker;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.api.History.HistoryInfo;
import org.codetracker.element.Attribute;
import org.codetracker.util.Background;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringType;

import java.util.*;
import java.util.stream.Collectors;

public class AttributeTrackerImpl extends BaseTracker implements AttributeTracker {
    private final AttributeTrackerChangeHistory changeHistory;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    public AttributeTrackerImpl(Repository repository, String startCommitId, String filePath, String attributeName, int attributeDeclarationLineNumber) {
        super(repository, startCommitId, filePath);
        this.changeHistory = new AttributeTrackerChangeHistory(attributeName, attributeDeclarationLineNumber);
    }

    @Override
    public History<Attribute> track() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Attribute start = getAttribute(umlModel, startVersion, changeHistory::isStartAttribute);
            if (start == null) {
            	throw new CodeElementNotFoundException(filePath, changeHistory.getAttributeName(), changeHistory.getAttributeDeclarationLineNumber());
            }
            start.setStart(true);
            changeHistory.get().addNode(start);

            changeHistory.addFirst(start);
            Map<String, List<String>> commitMap = new LinkedHashMap<>();
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            //what the last step read of the parent
            UMLModel lastLeftModel = null;
            String lastParentCommitId = null;
            String lastPath = null;
            while (!changeHistory.isEmpty()) {
                Attribute currentAttribute = changeHistory.poll();
                if (currentAttribute.isAdded() || currentAttribute.getVersion().getId().equals("0")) {
                    commits = null;
                    continue;
                }
                final String currentAttributeFilePath = currentAttribute.getFilePath();
                if (commits == null || !currentAttribute.getFilePath().equals(lastFileName)) {
                    lastFileName = currentAttribute.getFilePath();
                    commits = getCommits(repository, currentAttribute.getVersion().getId(), lastFileName, git);
                    if (commitMap.containsKey(currentAttribute.getVersion().getId()) && commitMap.get(currentAttribute.getVersion().getId()).equals(commits)) {
                    	break;
                    }
                    commitMap.put(currentAttribute.getVersion().getId(), commits);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (commits == null || analysedCommits.containsAll(commits))
                    break;
                //the lines of the attribute in the last version read, so that the commits that do not touch them are not parsed;
                //after a change, the last step read the version of the attribute that it queued
                UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentAttribute.getVersion().getId()) && lastPath.equals(currentAttributeFilePath) ?
                        UntouchedMethodCheck.carry(currentAttribute, lastLeftModel, untouchedMethodCheck.content(repository, lastParentCommitId, lastPath)) : null;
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
                                untouchedMethodCheck.content(repository, commitId, currentAttributeFilePath), untouchedMethodCheck.content(repository, parentCommitId, currentAttributeFilePath));
                        if (skipped != null) {
                            //NO CHANGE, as the step would find it
                            historyReport.analysedCommitsPlusPlus();
                            historyReport.step2PlusPlus();
                            carried = skipped;
                            continue;
                        }
                    }

                    //most steps need both versions
                    Background<UMLModel> left = "0".equals(parentCommitId) ? null : Background.start(() -> getUMLModel(parentCommitId, Collections.singleton(currentAttributeFilePath)));
                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentAttributeFilePath));
                    Attribute rightAttribute = getAttribute(rightModel, currentVersion, currentAttribute::equalIdentifierIgnoringVersion);
                    if (rightAttribute == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Attribute leftAttribute = Attribute.of(rightAttribute.getUmlAttribute(), parentVersion);
                        changeHistory.get().handleAdd(leftAttribute, rightAttribute, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftAttribute);
                        break;
                    }
                    UMLModel leftModel = left.get();
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(rightAttribute.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    lastLeftModel = leftModel;
                    lastParentCommitId = parentCommitId;
                    lastPath = currentAttributeFilePath;
                    //NO CHANGE
                    Attribute leftAttribute = getAttribute(leftModel, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                    if (leftAttribute != null) {
                        historyReport.step2PlusPlus();
                        //check if initializer changed
                        changeHistory.checkInitializerChange(rightAttribute, leftAttribute);
                        carried = leftAttribute.getFilePath().equals(currentAttributeFilePath) ?
                                UntouchedMethodCheck.carry(leftAttribute, leftModel, untouchedMethodCheck.content(repository, parentCommitId, currentAttributeFilePath)) : null;
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightAttribute.getFilePath(), (model, version) -> getAttribute(model, version, rightAttribute::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

                    carried = null;
                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightAttribute, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightAttribute) != null)) {
                        SourceFolderMove move = sourceFolderMove(getCommits(repository, parentCommitId, rightAttribute.getFilePath(), git), rightAttribute);
                        if (move != null)
                            move.addTo(changeHistory.get(), rightAttribute);
                        historyReport.step3PlusPlus();
                        break;
                    }
                    String extractedClassFilePath = null;
                    //Local Refactoring
                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
                    {
                        List<Refactoring> refactorings = umlModelDiffLocal.getRefactorings();
                        Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffLocal, refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffLocal));
                        boolean containerChanged = !attributeContainerChanged.isEmpty();

                        String renamedAttributeClassType = null;
                        for (Refactoring r : refactorings) {
                            if (r.getRefactoringType().equals(RefactoringType.RENAME_ATTRIBUTE)) {
                                RenameAttributeRefactoring renameAttributeRefactoring = (RenameAttributeRefactoring)r;
                                if (renameAttributeRefactoring.getRenamedAttribute().getType() != null &&
                                            rightAttribute.equalIdentifierIgnoringVersion(Attribute.of(renameAttributeRefactoring.getRenamedAttribute(), currentVersion))) {
                                    renamedAttributeClassType = renameAttributeRefactoring.getRenamedAttribute().getType().getClassType();
                                }
                                if (renamedAttributeClassType != null) {
                                	Map<String, String> renamedFilesHint = new HashMap<>();
                                    Set<String> filePathsBefore = new HashSet<>();
                                    Set<String> filePathsCurrent = new HashSet<>();
                                    populateFileSets(currentVersion.getId(), filePathsBefore, filePathsCurrent, renamedFilesHint);
                                    for (String filePath : filePathsCurrent) {
                                        if (filePath.endsWith("/" + renamedAttributeClassType + ".java") && !filePathsBefore.contains(filePath) && !renamedFilesHint.containsValue(filePath)) {
                                            extractedClassFilePath = filePath;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                        Set<Attribute> attributeRefactored = null;
                        if (extractedClassFilePath == null)
                            attributeRefactored = changeHistory.analyseAttributeRefactorings(refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                        else
                            attributeRefactored = Collections.emptySet();
                        boolean refactored = !attributeRefactored.isEmpty();

                        if (containerChanged || refactored) {
                            Set<Attribute> leftSideAttributes = new HashSet<>();
                            leftSideAttributes.addAll(attributeContainerChanged);
                            leftSideAttributes.addAll(attributeRefactored);
                            leftSideAttributes.forEach(changeHistory::addFirst);
                            historyReport.step4PlusPlus();
                            break;
                        }
                    }
                    //All refactorings
                    {
                        CommitModel commitModel = getCommitModel(commitId);
                        if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, currentAttribute.getFilePath(), s -> true, true);
                            UMLModelDiff umlModelDiffPartial = umlModelPairPartial.getLeft().diff(umlModelPairPartial.getRight());
                            List<Refactoring> refactoringsPartial = umlModelDiffPartial.getRefactorings();
                            Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffPartial, refactoringsPartial, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffPartial));
                            boolean containerChanged = !attributeContainerChanged.isEmpty();

                            Set<Attribute> attributeRefactored = changeHistory.analyseAttributeRefactorings(refactoringsPartial, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                            boolean refactored = !attributeRefactored.isEmpty();

                            if (containerChanged || refactored) {
                                Set<Attribute> leftSideAttributes = new HashSet<>();
                                leftSideAttributes.addAll(attributeContainerChanged);
                                leftSideAttributes.addAll(attributeRefactored);
                                leftSideAttributes.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                        {
                            Set<String> fileNames = getRightSideFileNames(currentAttribute.getFilePath(), currentAttribute.getUmlAttribute().getLocationInfo().getSourceFolder(), currentAttribute.getUmlAttribute().getClassName(), Collections.emptySet(), commitModel, umlModelDiffLocal);
                            if (extractedClassFilePath != null) {
                                fileNames.add(extractedClassFilePath);
                            }
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, currentAttribute.getFilePath(), fileNames::contains, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            List<Refactoring> refactorings = umlModelDiffAll.getRefactorings();

                            int moveAttributeRefactorings = 0;
                            for (Refactoring refactoring : refactorings) {
                                if (RefactoringType.MOVE_ATTRIBUTE.equals(refactoring.getRefactoringType())) {
                                    MoveAttributeRefactoring moveAttributeRefactoring = (MoveAttributeRefactoring) refactoring;
                                    Attribute movedAttribute = Attribute.of(moveAttributeRefactoring.getMovedAttribute(), currentVersion);
                                    if (rightAttribute.equalIdentifierIgnoringVersion(movedAttribute)) {
                                        fileNames.add(moveAttributeRefactoring.getOriginalAttribute().getLocationInfo().getFilePath());
                                        moveAttributeRefactorings++;
                                    }
                                }
                            }
                            if (moveAttributeRefactorings == 1) {
                                umlModelPairAll = getUMLModelPair(commitModel, currentAttribute.getFilePath(), fileNames::contains, false);
                                umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());
                                refactorings = umlModelDiffAll.getRefactorings();
                            }

                            Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffAll, refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffAll));
                            boolean containerChanged = !attributeContainerChanged.isEmpty();

                            Set<Attribute> attributeRefactored;
                            if (moveAttributeRefactorings <= 1) {
                                attributeRefactored = changeHistory.analyseAttributeRefactorings(refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                            }
                            else {
                                attributeRefactored = Collections.emptySet();
                            }
                            boolean refactored = !attributeRefactored.isEmpty();

                            if (containerChanged || refactored) {
                                Set<Attribute> leftAttributes = new HashSet<>();
                                leftAttributes.addAll(attributeContainerChanged);
                                leftAttributes.addAll(attributeRefactored);
                                leftAttributes.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }

                            if (changeHistory.isAttributeAdded(umlModelDiffAll, rightAttribute.getUmlAttribute().getLocationInfo().getSourceFolder(), rightAttribute.getUmlAttribute().getClassName(), currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getAllClassesDiff(umlModelDiffAll))) {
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

    public HistoryInfo<Attribute> blame() throws Exception {
        HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
        try (Git git = new Git(repository)) {
            Version startVersion = gitRepository.getVersion(startCommitId);
            UMLModel umlModel = getUMLModel(startCommitId, Collections.singleton(filePath));
            Attribute start = getAttribute(umlModel, startVersion, changeHistory::isStartAttribute);
            if (start == null) {
            	throw new CodeElementNotFoundException(filePath, changeHistory.getAttributeName(), changeHistory.getAttributeDeclarationLineNumber());
            }
            start.setStart(true);
            changeHistory.get().addNode(start);

            changeHistory.addFirst(start);
            Map<String, List<String>> commitMap = new LinkedHashMap<>();
            HashSet<String> analysedCommits = new HashSet<>();
            List<String> commits = null;
            String lastFileName = null;
            while (!changeHistory.isEmpty()) {
            	History.HistoryInfo<Attribute> blame = changeHistory.blameReturn();
            	if (blame != null) return blame;
                Attribute currentAttribute = changeHistory.poll();
                if (currentAttribute.isAdded() || currentAttribute.getVersion().getId().equals("0")) {
                    commits = null;
                    continue;
                }
                if (commits == null || !currentAttribute.getFilePath().equals(lastFileName)) {
                    lastFileName = currentAttribute.getFilePath();
                    commits = getCommits(repository, currentAttribute.getVersion().getId(), lastFileName, git);
                    if (commitMap.containsKey(currentAttribute.getVersion().getId()) && commitMap.get(currentAttribute.getVersion().getId()).equals(commits)) {
                    	break;
                    }
                    commitMap.put(currentAttribute.getVersion().getId(), commits);
                    historyReport.gitLogCommandCallsPlusPlus();
                    analysedCommits.clear();
                }
                if (commits == null || analysedCommits.containsAll(commits))
                    break;
                for (String commitId : commits) {
                    if (analysedCommits.contains(commitId))
                        continue;
                    //System.out.println("processing " + commitId);
                    analysedCommits.add(commitId);

                    Version currentVersion = gitRepository.getVersion(commitId);
                    String parentCommitId = gitRepository.getParentId(commitId);
                    Version parentVersion = gitRepository.getVersion(parentCommitId);


                    UMLModel rightModel = getUMLModel(commitId, Collections.singleton(currentAttribute.getFilePath()));
                    Attribute rightAttribute = getAttribute(rightModel, currentVersion, currentAttribute::equalIdentifierIgnoringVersion);
                    if (rightAttribute == null) {
                        continue;
                    }
                    historyReport.analysedCommitsPlusPlus();
                    if ("0".equals(parentCommitId)) {
                        Attribute leftAttribute = Attribute.of(rightAttribute.getUmlAttribute(), parentVersion);
                        changeHistory.get().handleAdd(leftAttribute, rightAttribute, "Initial commit!");
                        changeHistory.get().connectRelatedNodes();
                        changeHistory.add(leftAttribute);
                        break;
                    }
                    UMLModel leftModel = getUMLModel(parentCommitId, Collections.singleton(rightAttribute.getFilePath()));
                    if(leftModel.getClassList().isEmpty()) {
                        Set<String> filePathsBefore = new LinkedHashSet<String>();
                        Set<String> filePathsCurrent = new LinkedHashSet<String>();
                        Map<String, String> renamedFilesHint = new HashMap<String, String>();
                        populateFileSets(commitId, filePathsBefore, filePathsCurrent, renamedFilesHint);
                        String noExtension = FilenameUtils.removeExtension(rightAttribute.getFilePath());
                        Set<String> matchingNames = filePathsBefore.stream().filter(path -> path.startsWith(noExtension + ".")).collect(Collectors.toSet());
                        if(matchingNames.size() > 0) {
                            leftModel = getUMLModel(parentCommitId, matchingNames);
                        }
                    }
                    //NO CHANGE
                    Attribute leftAttribute = getAttribute(leftModel, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                    if (leftAttribute != null) {
                        historyReport.step2PlusPlus();
                        changeHistory.checkInitializerChange(rightAttribute, leftAttribute);
                        continue;
                    }

                    //NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInNonFirstParent(commitId, rightAttribute.getFilePath(), (model, version) -> getAttribute(model, version, rightAttribute::equalIdentifierIgnoringVersion) != null)) {
                        historyReport.step2PlusPlus();
                        continue;
                    }

                    //NO CHANGE IN ANOTHER SOURCE FOLDER OF A NON-FIRST PARENT OF A MERGE COMMIT
                    if (existsInOtherFolderOfNonFirstParent(commitId, rightAttribute, (model, version) -> SourceFolderMove.follow(changeHistory, model, version, rightAttribute) != null)) {
                        historyReport.step3PlusPlus();
                        break;
                    }
                    String extractedClassFilePath = null;
                    //Local Refactoring
                    UMLModelDiff umlModelDiffLocal = leftModel.diff(rightModel);
                    {
                        List<Refactoring> refactorings = umlModelDiffLocal.getRefactorings();
                        Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffLocal, refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffLocal));
                        boolean containerChanged = !attributeContainerChanged.isEmpty();

                        String renamedAttributeClassType = null;
                        for (Refactoring r : refactorings) {
                            if (r.getRefactoringType().equals(RefactoringType.RENAME_ATTRIBUTE)) {
                                RenameAttributeRefactoring renameAttributeRefactoring = (RenameAttributeRefactoring)r;
                                if (renameAttributeRefactoring.getRenamedAttribute().getType() != null &&
                                            rightAttribute.equalIdentifierIgnoringVersion(Attribute.of(renameAttributeRefactoring.getRenamedAttribute(), currentVersion))) {
                                    renamedAttributeClassType = renameAttributeRefactoring.getRenamedAttribute().getType().getClassType();
                                }
                                if (renamedAttributeClassType != null) {
                                    Map<String, String> renamedFilesHint = new HashMap<>();
                                    Set<String> filePathsBefore = new HashSet<>();
                                    Set<String> filePathsCurrent = new HashSet<>();
                                    populateFileSets(currentVersion.getId(), filePathsBefore, filePathsCurrent, renamedFilesHint);
                                    for (String filePath : filePathsCurrent) {
                                        if (filePath.endsWith("/" + renamedAttributeClassType + ".java") && !filePathsBefore.contains(filePath) && !renamedFilesHint.containsValue(filePath)) {
                                            extractedClassFilePath = filePath;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                        Set<Attribute> attributeRefactored = null;
                        if (extractedClassFilePath == null)
                            attributeRefactored = changeHistory.analyseAttributeRefactorings(refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                        else
                            attributeRefactored = Collections.emptySet();
                        boolean refactored = !attributeRefactored.isEmpty();

                        if (containerChanged || refactored) {
                            Set<Attribute> leftSideAttributes = new HashSet<>();
                            leftSideAttributes.addAll(attributeContainerChanged);
                            leftSideAttributes.addAll(attributeRefactored);
                            leftSideAttributes.forEach(changeHistory::addFirst);
                            historyReport.step4PlusPlus();
                            break;
                        }
                    }
                    //All refactorings
                    {
                        CommitModel commitModel = getCommitModel(commitId);
                        if (!commitModel.moveSourceFolderRefactorings.isEmpty()) {
                            Pair<UMLModel, UMLModel> umlModelPairPartial = getUMLModelPair(commitModel, currentAttribute.getFilePath(), s -> true, true);
                            UMLModelDiff umlModelDiffPartial = umlModelPairPartial.getLeft().diff(umlModelPairPartial.getRight());
                            List<Refactoring> refactoringsPartial = umlModelDiffPartial.getRefactorings();
                            Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffPartial, refactoringsPartial, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffPartial));
                            boolean containerChanged = !attributeContainerChanged.isEmpty();

                            Set<Attribute> attributeRefactored = changeHistory.analyseAttributeRefactorings(refactoringsPartial, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                            boolean refactored = !attributeRefactored.isEmpty();

                            if (containerChanged || refactored) {
                                Set<Attribute> leftSideAttributes = new HashSet<>();
                                leftSideAttributes.addAll(attributeContainerChanged);
                                leftSideAttributes.addAll(attributeRefactored);
                                leftSideAttributes.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }
                        }
                        {
                            Set<String> fileNames = getRightSideFileNames(currentAttribute.getFilePath(), currentAttribute.getUmlAttribute().getLocationInfo().getSourceFolder(), currentAttribute.getUmlAttribute().getClassName(), Collections.emptySet(), commitModel, umlModelDiffLocal);
                            if (extractedClassFilePath != null) {
                                fileNames.add(extractedClassFilePath);
                            }
                            Pair<UMLModel, UMLModel> umlModelPairAll = getUMLModelPair(commitModel, currentAttribute.getFilePath(), fileNames::contains, false);
                            UMLModelDiff umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());

                            List<Refactoring> refactorings = umlModelDiffAll.getRefactorings();

                            int moveAttributeRefactorings = 0;
                            for (Refactoring refactoring : refactorings) {
                                if (RefactoringType.MOVE_ATTRIBUTE.equals(refactoring.getRefactoringType())) {
                                    MoveAttributeRefactoring moveAttributeRefactoring = (MoveAttributeRefactoring) refactoring;
                                    Attribute movedAttribute = Attribute.of(moveAttributeRefactoring.getMovedAttribute(), currentVersion);
                                    if (rightAttribute.equalIdentifierIgnoringVersion(movedAttribute)) {
                                        fileNames.add(moveAttributeRefactoring.getOriginalAttribute().getLocationInfo().getFilePath());
                                        moveAttributeRefactorings++;
                                    }
                                }
                            }
                            if (moveAttributeRefactorings == 1) {
                                umlModelPairAll = getUMLModelPair(commitModel, currentAttribute.getFilePath(), fileNames::contains, false);
                                umlModelDiffAll = umlModelPairAll.getLeft().diff(umlModelPairAll.getRight());
                                refactorings = umlModelDiffAll.getRefactorings();
                            }

                            Set<Attribute> attributeContainerChanged = changeHistory.isAttributeContainerChanged(umlModelDiffAll, refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getClassMoveDiffList(umlModelDiffAll));
                            boolean containerChanged = !attributeContainerChanged.isEmpty();

                            Set<Attribute> attributeRefactored;
                            if (moveAttributeRefactorings <= 1) {
                                attributeRefactored = changeHistory.analyseAttributeRefactorings(refactorings, currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                            }
                            else {
                                attributeRefactored = Collections.emptySet();
                            }
                            boolean refactored = !attributeRefactored.isEmpty();

                            if (containerChanged || refactored) {
                                Set<Attribute> leftAttributes = new HashSet<>();
                                leftAttributes.addAll(attributeContainerChanged);
                                leftAttributes.addAll(attributeRefactored);
                                leftAttributes.forEach(changeHistory::addFirst);
                                historyReport.step5PlusPlus();
                                break;
                            }

                            if (changeHistory.isAttributeAdded(umlModelDiffAll, rightAttribute.getUmlAttribute().getLocationInfo().getSourceFolder(), rightAttribute.getUmlAttribute().getClassName(), currentVersion, parentVersion, rightAttribute::equalIdentifierIgnoringVersion, getAllClassesDiff(umlModelDiffAll))) {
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
