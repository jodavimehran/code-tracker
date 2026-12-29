package org.codetracker;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.AttributeTracker;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.change.ChangeFactory;
import org.codetracker.change.Change.Type;
import org.codetracker.element.Attribute;
import org.codetracker.util.Background;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.api.RefactoringType;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.decomposition.AbstractExpression;
import gr.uom.java.xmi.diff.MoveAttributeRefactoring;
import gr.uom.java.xmi.diff.RenameAttributeRefactoring;
import gr.uom.java.xmi.diff.UMLModelDiff;

public class AttributeTrackerWithLocalFiles extends BaseTrackerWithLocalFiles implements AttributeTracker {
	private final AttributeTrackerChangeHistory changeHistory;
	private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

	public AttributeTrackerWithLocalFiles(String cloneURL, String startCommitId, String filePath, String attributeName, int attributeDeclarationLineNumber) {
		super(cloneURL, startCommitId, filePath);
		this.changeHistory = new AttributeTrackerChangeHistory(attributeName, attributeDeclarationLineNumber);
	}

    @Override
    public History<Attribute> track() throws Exception {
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
        Attribute start = getAttribute(umlModel, startVersion, changeHistory::isStartAttribute);
        String startFilePath = start.getFilePath();
        if (start == null) {
        	throw new CodeElementNotFoundException(filePath, changeHistory.getAttributeName(), changeHistory.getAttributeDeclarationLineNumber());
        }
        start.setStart(true);
        changeHistory.get().addNode(start);

        changeHistory.addFirst(start);
        HashSet<String> analysedCommits = new HashSet<>();
        List<String> commits = null;
        String lastFileName = null;
        File jsonFile = null;
        //what the last step read of the parent
        UMLModel lastLeftModel = null;
        String lastLeftContent = null;
        String lastParentCommitId = null;
        String lastPath = null;
        while (!changeHistory.isEmpty()) {
            Attribute currentAttribute = changeHistory.poll();
            if (currentAttribute.isAdded()) {
                commits = null;
                continue;
            }
            final String currentAttributeFilePath = currentAttribute.getFilePath();
            if (commits == null || !currentAttribute.getFilePath().equals(lastFileName)) {
                lastFileName = currentAttribute.getFilePath();
                String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
        		String className = startFilePath.substring(startFilePath.lastIndexOf("/") + 1);
        		className = className.endsWith(".java") ? className.substring(0, className.length()-5) : className;
                String jsonPath = System.getProperty("user.dir") + "/src/test/resources/attribute/" + repoName + "-" + className + "-" + changeHistory.getAttributeName() + ".json";
                jsonFile = new File(jsonPath);
                commits = getCommits(currentAttribute.getVersion().getId(), jsonFile);
                historyReport.gitLogCommandCallsPlusPlus();
                analysedCommits.clear();
            }
            if (commits == null || analysedCommits.containsAll(commits))
                break;
            //the lines of the attribute in the last version read, so that the commits that do not touch them are not parsed;
            //after a change, the last step read the version of the attribute that it queued
            UntouchedMethodCheck.Carried carried = lastLeftModel != null && lastParentCommitId.equals(currentAttribute.getVersion().getId()) && lastPath.equals(currentAttributeFilePath) ?
                    UntouchedMethodCheck.carry(currentAttribute, lastLeftModel, lastLeftContent) : null;
            for (String commitId : commits) {
                if (analysedCommits.contains(commitId))
                    continue;
                //System.out.println("processing " + commitId);
                analysedCommits.add(commitId);

                CommitModel lightCommitModel = getLightCommitModel(commitId, currentAttributeFilePath);
                String parentCommitId = lightCommitModel.parentCommitId;
                Version currentVersion = new VersionImpl(commitId, 0, 0, "");
                Version parentVersion = new VersionImpl(parentCommitId, 0, 0, "");
            	
                String leftContent = lightCommitModel.fileContentsBeforeOriginal.get(currentAttributeFilePath);
                if (carried != null) {
                    UntouchedMethodCheck.Carried skipped = "0".equals(parentCommitId) ? null : untouchedMethodCheck.skip(carried,
                            lightCommitModel.fileContentsCurrentOriginal.get(currentAttributeFilePath), leftContent);
                    if (skipped != null) {
                        //NO CHANGE, as the step would find it
                        historyReport.analysedCommitsPlusPlus();
                        historyReport.step2PlusPlus();
                        carried = skipped;
                        continue;
                    }
                }
            	Background<UMLModel> left = Background.start(() -> GitHistoryRefactoringMinerImpl.createModel(lightCommitModel.fileContentsBeforeOriginal, lightCommitModel.repositoryDirectoriesBefore));
            	UMLModel rightModel = GitHistoryRefactoringMinerImpl.createModel(lightCommitModel.fileContentsCurrentOriginal, lightCommitModel.repositoryDirectoriesCurrent);
            	rightModel.setPartial(true);
            	UMLModel leftModel = left.get();
            	leftModel.setPartial(true);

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
                lastLeftModel = leftModel;
                lastLeftContent = leftContent;
                lastParentCommitId = parentCommitId;
                lastPath = currentAttributeFilePath;
                //NO CHANGE
                Attribute leftAttribute = getAttribute(leftModel, parentVersion, rightAttribute::equalIdentifierIgnoringVersion);
                if (leftAttribute != null) {
                    historyReport.step2PlusPlus();
                    //check if initializer changed
                    AbstractExpression leftInitializer = leftAttribute.getUmlAttribute().getVariableDeclaration().getInitializer();
					AbstractExpression rightInitializer = rightAttribute.getUmlAttribute().getVariableDeclaration().getInitializer();
					if (leftInitializer != null && rightInitializer != null) {
                    	if (!leftInitializer.getString().equals(rightInitializer.getString())) {
                            changeHistory.get().addChange(leftAttribute, rightAttribute, ChangeFactory.forAttribute(Type.INITIALIZER_CHANGE));
                            changeHistory.add(leftAttribute);
                    	}
                    }
					else if (leftInitializer == null && rightInitializer != null) {
						changeHistory.get().addChange(leftAttribute, rightAttribute, ChangeFactory.forAttribute(Type.INITIALIZER_ADDED));
						changeHistory.add(leftAttribute);
					}
					else if (leftInitializer != null && rightInitializer == null) {
						changeHistory.get().addChange(leftAttribute, rightAttribute, ChangeFactory.forAttribute(Type.INITIALIZER_REMOVED));
						changeHistory.add(leftAttribute);
					}
                    carried = leftAttribute.getFilePath().equals(currentAttributeFilePath) ? UntouchedMethodCheck.carry(leftAttribute, leftModel, leftContent) : null;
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
                    SourceFolderMove move = sourceFolderMove(parentCommitId, jsonFile, rightAttribute);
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
                                CommitModel commitModel = getCommitModel(currentVersion.getId());
                                for (String filePath : commitModel.fileContentsCurrentOriginal.keySet()) {
                                    if (filePath.endsWith("/" + renamedAttributeClassType + ".java") && !commitModel.fileContentsBeforeOriginal.keySet().contains(filePath) && !commitModel.renamedFilesHint.containsValue(filePath)) {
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
