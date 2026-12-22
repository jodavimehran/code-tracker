package org.codetracker.util;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import gr.uom.java.xmi.UMLModel;

import org.codetracker.VersionImpl;
import org.codetracker.api.CodeElement;
import org.codetracker.api.Version;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl.ChangedFileInfo;

public class CodeElementLocatorWithLocalFiles extends AbstractCodeElementLocator {
	private final String cloneURL;
    private static final String REPOS = System.getProperty("user.dir") + "/oracle/commits";

    public CodeElementLocatorWithLocalFiles(String cloneURL, String commitId, String filePath, String name, int lineNumber) {
    	super(commitId, filePath, name, lineNumber);
    	this.cloneURL = cloneURL;
    }

    public CodeElementLocatorWithLocalFiles(String cloneURL, String commitId, String filePath, int lineNumber) {
    	super(commitId, filePath, lineNumber);
    	this.cloneURL = cloneURL;
    }

    private UMLModel getUMLModel() throws Exception {
    	Set<String> repositoryDirectoriesBefore = ConcurrentHashMap.newKeySet();
		Set<String> repositoryDirectoriesCurrent = ConcurrentHashMap.newKeySet();
		Map<String, String> fileContentsBefore = new ConcurrentHashMap<String, String>();
		Map<String, String> fileContentsCurrent = new ConcurrentHashMap<String, String>();
		Map<String, String> renamedFilesHint = new ConcurrentHashMap<String, String>();
		GitHistoryRefactoringMinerImpl miner = new GitHistoryRefactoringMinerImpl();
		ChangedFileInfo info = miner.populateWithGitHubAPIAndSaveFiles(cloneURL, commitId, 
				fileContentsBefore, fileContentsCurrent, renamedFilesHint, repositoryDirectoriesBefore, repositoryDirectoriesCurrent, new File(REPOS));
		Map<String, String> filesBefore = new LinkedHashMap<String, String>();
		Map<String, String> filesCurrent = new LinkedHashMap<String, String>();
		for(String fileName : info.getFilesBefore()) {
			if(fileContentsBefore.containsKey(fileName)) {
				filesBefore.put(fileName, fileContentsBefore.get(fileName));
			}
		}
		for(String fileName : info.getFilesCurrent()) {
			if(fileContentsCurrent.containsKey(fileName)) {
				filesCurrent.put(fileName, fileContentsCurrent.get(fileName));
			}
		}
		GitHistoryRefactoringMinerImpl.processIdenticalFiles(filesBefore, filesCurrent, renamedFilesHint, false);
		return GitHistoryRefactoringMinerImpl.createModel(filesCurrent, repositoryDirectoriesCurrent);
    }

    public CodeElement locate() throws Exception {
    	if (name == null) {
    		return locateWithoutName();
    	}
        Version version = new VersionImpl(commitId, 0, 0, "");
        UMLModel umlModel = getUMLModel();
        return locateWithName(version, umlModel);
    }

    private CodeElement locateWithoutName() throws Exception {
        Version version = new VersionImpl(commitId, 0, 0, "");
        UMLModel umlModel = getUMLModel();
        return locateWithoutName(version, umlModel);
    }
}
