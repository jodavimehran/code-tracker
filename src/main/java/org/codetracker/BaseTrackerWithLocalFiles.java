package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.io.FileUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.Version;
import org.codetracker.element.BaseCodeElement;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl.ChangedFileInfo;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;

public abstract class BaseTrackerWithLocalFiles extends AbstractTracker {
    protected final String cloneURL;
    private static final String REPOS = System.getProperty("user.dir") + "/oracle/commits";
    //the last light commit model read: a tracker may read a commit to tell whether to skip it, and again to step it
    private List<String> lastLightCommitModelKey;
    private CommitModel lastLightCommitModel;

    public BaseTrackerWithLocalFiles(String cloneURL, String startCommitId, String filePath) {
        super(startCommitId, filePath);
        this.cloneURL = cloneURL;
    }

    protected static List<String> getCommits(String commitId, File jsonFile) throws IOException, GitAPIException {
    	if (commitId.equals("0")) {
        	return Collections.emptyList();
        }
    	if(jsonFile.exists()) {
        	final ObjectMapper mapper = new ObjectMapper();
			GitLog gitLog = mapper.readValue(jsonFile, GitLog.class);
			Map<String, List<String>> map = gitLog.getCommitLogMap();
			return map.get(commitId);
    	}
    	return Collections.emptyList();
    }

    public void populateFileSets(String commitId, Set<String> filePathsBefore, Set<String> filePathsCurrent, Map<String, String> renamedFilesHint) throws Exception {
    	File rootFolder = new File(REPOS);
    	String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
		String jsonFilePath = repoName + "-" + commitId + ".json";
		File jsonFile = new File(rootFolder, jsonFilePath);
		if(jsonFile.exists()) {
			final ObjectMapper mapper = new ObjectMapper();
			ChangedFileInfo changedFileInfo = mapper.readValue(jsonFile, ChangedFileInfo.class);
			filePathsBefore.addAll(changedFileInfo.getFilesBefore());
			filePathsCurrent.addAll(changedFileInfo.getFilesCurrent());
			renamedFilesHint.putAll(changedFileInfo.getRenamedFilesHint());
		}
    }

    public CommitModel getLightCommitModel(String commitId, String currentMethodFilePath) throws Exception {
        List<String> key = List.of(commitId, currentMethodFilePath);
        if (lastLightCommitModel == null || !key.equals(lastLightCommitModelKey)) {
            lastLightCommitModel = readLightCommitModel(commitId, currentMethodFilePath);
            lastLightCommitModelKey = key;
        }
        return lastLightCommitModel;
    }

    private CommitModel readLightCommitModel(String commitId, String currentMethodFilePath) throws Exception {
    	File rootFolder = new File(REPOS);
    	final String systemFileSeparator = Matcher.quoteReplacement(File.separator);
    	String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
		String jsonFilePath = repoName + "-" + commitId + ".json";
		File jsonFile = new File(rootFolder, jsonFilePath);
		if(jsonFile.exists()) {
			final ObjectMapper mapper = new ObjectMapper();
			ChangedFileInfo changedFileInfo = mapper.readValue(jsonFile, ChangedFileInfo.class);
			String parentCommitId = changedFileInfo.getParentCommitId();
			Set<String> repositoryDirectoriesBefore = ConcurrentHashMap.newKeySet();
			Set<String> repositoryDirectoriesCurrent = ConcurrentHashMap.newKeySet();
			Map<String, String> fileContentsBefore = new ConcurrentHashMap<String, String>();
			Map<String, String> fileContentsCurrent = new ConcurrentHashMap<String, String>();
			Map<String, String> renamedFilesHint = new ConcurrentHashMap<String, String>();
			repositoryDirectoriesBefore.addAll(changedFileInfo.getRepositoryDirectoriesBefore());
			repositoryDirectoriesCurrent.addAll(changedFileInfo.getRepositoryDirectoriesCurrent());
			renamedFilesHint.putAll(changedFileInfo.getRenamedFilesHint());
			for(String filePathBefore : changedFileInfo.getFilesBefore()) {
				if(filePathBefore.equals(currentMethodFilePath)) {
					String fullPath = rootFolder + File.separator + repoName + "-" + parentCommitId + File.separator + filePathBefore.replaceAll("/", systemFileSeparator);
					String contents = FileUtils.readFileToString(new File(fullPath));
					fileContentsBefore.put(filePathBefore, contents);
				}
			}
			for(String filePathCurrent : changedFileInfo.getFilesCurrent()) {
				if(filePathCurrent.equals(currentMethodFilePath)) {
					String fullPath = rootFolder + File.separator + repoName + "-" + commitId + File.separator + filePathCurrent.replaceAll("/", systemFileSeparator);
					String contents = FileUtils.readFileToString(new File(fullPath));
					fileContentsCurrent.put(filePathCurrent, contents);
				}
			}
			return new CommitModel(parentCommitId, repositoryDirectoriesBefore, fileContentsBefore, fileContentsBefore, repositoryDirectoriesCurrent, fileContentsCurrent, fileContentsCurrent, renamedFilesHint, Collections.emptyList(),
					changedFileInfo.getCommitTime(), changedFileInfo.getAuthoredTime(), changedFileInfo.getCommitAuthorName());
		}
		return null;
    }

    public CommitModel getCommitModel(String commitId) throws Exception {
    	Set<String> repositoryDirectoriesBefore = ConcurrentHashMap.newKeySet();
		Set<String> repositoryDirectoriesCurrent = ConcurrentHashMap.newKeySet();
		Map<String, String> fileContentsBefore = new ConcurrentHashMap<String, String>();
		Map<String, String> fileContentsCurrent = new ConcurrentHashMap<String, String>();
		Map<String, String> renamedFilesHint = new ConcurrentHashMap<String, String>();
		GitHistoryRefactoringMinerImpl miner = new GitHistoryRefactoringMinerImpl();
		ChangedFileInfo info = miner.populateWithGitHubAPIAndSaveFiles(cloneURL, commitId, 
				fileContentsBefore, fileContentsCurrent, renamedFilesHint, repositoryDirectoriesBefore, repositoryDirectoriesCurrent, new File(REPOS));

        Map<String, String> fileContentsBeforeTrimmed = new HashMap<>(fileContentsBefore);
        Map<String, String> fileContentsCurrentTrimmed = new HashMap<>(fileContentsCurrent);
        List<Refactoring> renamedModuleRefactorings = new ArrayList<>();
        List<MoveSourceFolderRefactoring> moveSourceFolderRefactorings = GitHistoryRefactoringMinerImpl.processIdenticalFiles(fileContentsBeforeTrimmed, fileContentsCurrentTrimmed, renamedFilesHint, false, repositoryDirectoriesBefore, repositoryDirectoriesCurrent, renamedModuleRefactorings);

        return new CommitModel(info.getParentCommitId(), repositoryDirectoriesBefore, fileContentsBefore, fileContentsBeforeTrimmed, repositoryDirectoriesCurrent, fileContentsCurrent, fileContentsCurrentTrimmed, renamedFilesHint, moveSourceFolderRefactorings, renamedModuleRefactorings,
        		info.getCommitTime(), info.getAuthoredTime(), info.getCommitAuthorName());
    }

    /**
     * Local counterpart of {@link BaseTracker#existsInNonFirstParent}: the non-first parents of a merge are read from
     * RefactoringMiner's per-parent cache entries ({@code <repo>-<commit>-parent-<N>.json}); a commit without them has none.
     */
    protected boolean existsInNonFirstParent(String commitId, String filePath, BiPredicate<UMLModel, Version> existsUnchanged) throws Exception {
        File rootFolder = new File(REPOS);
        final String systemFileSeparator = Matcher.quoteReplacement(File.separator);
        String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
        final ObjectMapper mapper = new ObjectMapper();
        for (int i = 1; ; i++) {
            File jsonFile = new File(rootFolder, repoName + "-" + commitId + "-parent-" + i + ".json");
            if (!jsonFile.exists())
                return false;
            ChangedFileInfo changedFileInfo = mapper.readValue(jsonFile, ChangedFileInfo.class);
            String parentCommitId = changedFileInfo.getParentCommitId();
            if (changedFileInfo.getFilesBefore().contains(filePath)) {
                String fullPath = rootFolder + File.separator + repoName + "-" + parentCommitId + File.separator + filePath.replaceAll("/", systemFileSeparator);
                Map<String, String> fileContents = Collections.singletonMap(filePath, FileUtils.readFileToString(new File(fullPath)));
                UMLModel parentModel = GitHistoryRefactoringMinerImpl.createModel(fileContents, new HashSet<>(changedFileInfo.getRepositoryDirectoriesBefore()));
                parentModel.setPartial(true);
                if (existsUnchanged.test(parentModel, new VersionImpl(parentCommitId, 0, 0, "")))
                    return true;
            }
        }
    }

    /**
     * Local counterpart of {@link BaseTracker#existsInOtherFolderOfNonFirstParent}: the entry of the parent lists the file
     * in the other source folder.
     */
    protected boolean existsInOtherFolderOfNonFirstParent(String commitId, BaseCodeElement element, BiPredicate<UMLModel, Version> existsUnchanged) throws Exception {
        for (int i = 1; ; i++) {
            ChangedFileInfo info = readChangedFileInfo(commitId + "-parent-" + i);
            if (info == null)
                return false;
            if (info.getFilesBefore().contains(element.getFilePath()))
                continue;
            String path = SourceFolderMove.fileInOtherSourceFolder(info.getFilesBefore(), element);
            if (path != null && existsUnchanged.test(readModel(info.getParentCommitId(), path, info.getRepositoryDirectoriesBefore()), new VersionImpl(info.getParentCommitId(), 0, 0, "")))
                return true;
        }
    }

    /** Local counterpart of {@link BaseTracker#sourceFolderMove}. */
    protected SourceFolderMove sourceFolderMove(String startCommitId, File jsonFile, BaseCodeElement element) throws Exception {
        List<String> commits = getCommits(startCommitId, jsonFile);
        if (commits == null)
            throw new IOException("The commits before " + startCommitId + " are missing from " + jsonFile);
        return sourceFolderMove(commits, element);
    }

    protected SourceFolderMove sourceFolderMove(List<String> commits, BaseCodeElement element) throws Exception {
        String filePath = element.getFilePath();
        for (String commitId : commits) {
            ChangedFileInfo info = readChangedFileInfo(commitId);
            if (info == null)
                throw new IOException("Commit " + commitId + " of " + cloneURL + " is missing from the cache " + REPOS);
            boolean added = !info.getFilesBefore().contains(filePath);
            ChangedFileInfo parentInfo;
            for (int i = 1; added && (parentInfo = readChangedFileInfo(commitId + "-parent-" + i)) != null; i++)
                added = !parentInfo.getFilesBefore().contains(filePath);
            if (!added)
                continue;
            String pathBefore = SourceFolderMove.fileInOtherSourceFolder(info.getFilesBefore(), element);
            if (pathBefore == null || info.getFilesCurrent().contains(pathBefore))
                return null;
            return new SourceFolderMove(pathBefore, readModel(info.getParentCommitId(), pathBefore, info.getRepositoryDirectoriesBefore()), new VersionImpl(info.getParentCommitId(), 0, 0, ""),
                    filePath, readModel(commitId, filePath, info.getRepositoryDirectoriesCurrent()), new VersionImpl(commitId, 0, 0, ""));
        }
        return null;
    }

    /** Local counterpart of {@link BaseTracker#identicalFileInOtherFolderOfNonFirstParent}. */
    protected Pair<UMLModel, Version> identicalFileInOtherFolderOfNonFirstParent(String commitId, BaseCodeElement element) throws Exception {
        //the entry of the commit lists the files that differ from its first parent
        ChangedFileInfo commitInfo = readChangedFileInfo(commitId);
        if (commitInfo == null || !commitInfo.getFilesCurrent().contains(element.getFilePath()))
            return null;
        File inCommit = new File(new File(REPOS, getRepositoryName() + "-" + commitId), element.getFilePath());
        ChangedFileInfo info;
        for (int i = 1; (info = readChangedFileInfo(commitId + "-parent-" + i)) != null; i++) {
            if (info.getFilesBefore().contains(element.getFilePath()))
                continue;
            String path = SourceFolderMove.fileInOtherSourceFolder(info.getFilesBefore(), element);
            if (path != null && FileUtils.contentEquals(new File(new File(REPOS, getRepositoryName() + "-" + info.getParentCommitId()), path), inCommit))
                return Pair.of(readModel(info.getParentCommitId(), path, info.getRepositoryDirectoriesBefore()), new VersionImpl(info.getParentCommitId(), 0, 0, ""));
        }
        return null;
    }

    private String getRepositoryName() {
        return cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
    }

    /** The cache entry with the given name, without the name of the repository, or null if there is none. */
    private ChangedFileInfo readChangedFileInfo(String name) throws IOException {
        File jsonFile = new File(REPOS, getRepositoryName() + "-" + name + ".json");
        return jsonFile.exists() ? new ObjectMapper().readValue(jsonFile, ChangedFileInfo.class) : null;
    }

    private UMLModel readModel(String commitId, String filePath, Collection<String> repositoryDirectories) throws Exception {
        String content = FileUtils.readFileToString(new File(new File(REPOS, getRepositoryName() + "-" + commitId), filePath));
        UMLModel model = GitHistoryRefactoringMinerImpl.createModel(Collections.singletonMap(filePath, content), new HashSet<>(repositoryDirectories));
        model.setPartial(true);
        return model;
    }

    /** The light commit model of a commit that the tracker cannot do without. */
    protected CommitModel getRequiredLightCommitModel(String commitId, String filePath) throws Exception {
        CommitModel lightCommitModel = getLightCommitModel(commitId, filePath);
        if (lightCommitModel == null)
            throw new IOException("Commit " + commitId + " of " + cloneURL + " is missing from the cache " + REPOS);
        return lightCommitModel;
    }

    /**
     * Local counterpart of {@link BaseTracker#fileUnchangedOnlyInNonFirstParent}. It compares the cached file contents, because
     * the per-parent cache entries do not list all files that differ from that parent.
     */
    protected boolean fileUnchangedOnlyInNonFirstParent(String commitId, String filePath) throws IOException {
        String repoName = cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
        final ObjectMapper mapper = new ObjectMapper();
        for (int i = 1; ; i++) {
            File jsonFile = new File(REPOS, repoName + "-" + commitId + "-parent-" + i + ".json");
            if (!jsonFile.exists())
                return false;
            //the entry of the commit lists the files that differ from its first parent
            if (i == 1 && !mapper.readValue(new File(REPOS, repoName + "-" + commitId + ".json"), ChangedFileInfo.class).getFilesCurrent().contains(filePath))
                return false;
            String parentCommitId = mapper.readValue(jsonFile, ChangedFileInfo.class).getParentCommitId();
            File inParent = new File(new File(REPOS, repoName + "-" + parentCommitId), filePath);
            File inCommit = new File(new File(REPOS, repoName + "-" + commitId), filePath);
            if (inParent.exists() && FileUtils.contentEquals(inParent, inCommit))
                return true;
        }
    }
}
