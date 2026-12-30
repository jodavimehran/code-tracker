package org.codetracker;

import gr.uom.java.xmi.*;
import gr.uom.java.xmi.diff.*;

import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.util.CommitFiles;
import org.codetracker.util.GitRepository;
import org.codetracker.util.GraftRevWalk;
import org.codetracker.util.IRepository;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.ChangedPathTreeFilter;
import org.eclipse.jgit.treewalk.filter.PathSuffixFilter;
import org.eclipse.jgit.lib.ObjectId;
import org.codetracker.api.Version;
import org.refactoringminer.api.Refactoring;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;
import org.refactoringminer.util.GitServiceImpl;

import java.io.IOException;
import java.util.*;

public abstract class BaseTracker extends AbstractTracker {
    protected final GitServiceImpl gitService = new GitServiceImpl();
    protected final Repository repository;
    protected final IRepository gitRepository;
    public BaseTracker(Repository repository, String startCommitId, String filePath) {
        super(startCommitId, filePath);
		this.repository = repository;
        this.gitRepository = new GitRepository(repository);
    }

    protected static List<String> getCommits(Repository repository, String startCommitId, String filePath, Git git) throws IOException, GitAPIException {
        if (startCommitId.equals("0")) {
        	return Collections.emptyList();
        }
        //the same walk as git.log().add(startCommitId).addPath(filePath).setRevFilter(RevFilter.ALL), but following the grafts in .git/info/grafts
        List<String> list = new ArrayList<>();
        try (RevWalk walk = new GraftRevWalk(repository)) {
            walk.setTreeFilter(ChangedPathTreeFilter.create(filePath));
            walk.setRevFilter(RevFilter.ALL);
            walk.markStart(walk.parseCommit(repository.resolve(startCommitId)));
            for (RevCommit revCommit : walk) {
                list.add(revCommit.getId().getName());
            }
        }
        /*
        if(jsonFile.exists()) {
        	final ObjectMapper mapper = new ObjectMapper();
			GitLog gitLog = mapper.readValue(jsonFile, GitLog.class);
			Map<String, List<String>> map = gitLog.getCommitLogMap();
			map.put(startCommitId, list);
			jsonFile.delete();
			mapper.writeValue(jsonFile, gitLog);
        }
        else {
        	Map<String, List<String>> map = new LinkedHashMap<>();
        	map.put(startCommitId, list);
        	final ObjectMapper mapper = new ObjectMapper();
    		mapper.writeValue(jsonFile, new GitLog(map));
        }
        */
        return list;
    }

    public static UMLModel getUMLModel(Repository repository, String commitId, Set<String> fileNames) throws Exception {
        if (fileNames == null || fileNames.isEmpty())
            return null;
        try (RevWalk walk = new GraftRevWalk(repository)) {
            RevCommit revCommit = walk.parseCommit(repository.resolve(commitId));
            UMLModel umlModel = getUmlModel(repository, revCommit, fileNames);
            umlModel.setPartial(true);
            return umlModel;
        }
    }

    public static UMLModel getUmlModel(Repository repository, RevCommit commit, Set<String> filePaths) throws Exception {
        return GitHistoryRefactoringMinerImpl.createModel(CommitFiles.contents(repository, commit, filePaths), CommitFiles.directories(repository, commit));
    }

    protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
        return getUMLModel(repository, commitId, fileNames);
    }

    public void populateFileSets(String commitId, Set<String> filePathsBefore, Set<String> filePathsCurrent, Map<String, String> renamedFilesHint) throws Exception {
    	try (RevWalk walk = new GraftRevWalk(repository)) {
            RevCommit currentCommit = walk.parseCommit(repository.resolve(commitId));
            RevCommit parentCommit1 = null;
            if (currentCommit.getParentCount() == 1 || currentCommit.getParentCount() == 2) {
                walk.parseCommit(currentCommit.getParent(0));
                parentCommit1 = currentCommit.getParent(0);
            }
            if (parentCommit1 != null) {
                gitService.fileTreeDiff(repository, currentCommit, filePathsBefore, filePathsCurrent, renamedFilesHint);
            }
    	}
    }

    public CommitModel getCommitModel(String commitId) throws Exception {
        try (RevWalk walk = new GraftRevWalk(repository)) {
            RevCommit currentCommit = walk.parseCommit(repository.resolve(commitId));
            RevCommit parentCommit1 = null;
            if (currentCommit.getParentCount() == 1 || currentCommit.getParentCount() == 2) {
                walk.parseCommit(currentCommit.getParent(0));
                parentCommit1 = currentCommit.getParent(0);
            }
            RevCommit parentCommit2 = null;
            if (currentCommit.getParentCount() == 2) {
//                walk.parseCommit(currentCommit.getParent(1));
//                parentCommit2 = currentCommit.getParent(1);
            }
            CommitModel commitModel = getCommitModel(parentCommit1, parentCommit2, currentCommit);
            return commitModel;
        }
    }

    private CommitModel getCommitModel(RevCommit parentCommit1, RevCommit parentCommit2, RevCommit currentCommit) throws Exception {
        Map<String, String> renamedFilesHint = new HashMap<>();
        Set<String> filePathsBefore1 = new HashSet<>();
        Set<String> filePathsCurrent1 = new HashSet<>();
        if (parentCommit1 != null) {
            gitService.fileTreeDiff(repository, currentCommit, filePathsBefore1, filePathsCurrent1, renamedFilesHint);
        }

        Set<String> filePathsBefore2 = new HashSet<>();
        Set<String> filePathsCurrent2 = new HashSet<>();
        if (parentCommit2 != null) {
            gitService.fileTreeDiff(repository, currentCommit, filePathsBefore2, filePathsCurrent2, renamedFilesHint);
        }

        Set<String> repositoryDirectoriesBefore = new LinkedHashSet<String>();
        Map<String, String> fileContentsBefore = new LinkedHashMap<String, String>();

        Set<String> repositoryDirectoriesCurrent = new LinkedHashSet<String>();
        Map<String, String> fileContentsCurrent = new LinkedHashMap<String, String>();

        if (parentCommit1 != null) {
            GitHistoryRefactoringMinerImpl.populateFileContents(repository, parentCommit1, filePathsBefore1, fileContentsBefore, repositoryDirectoriesBefore);
        }
        if (parentCommit2 != null) {
            GitHistoryRefactoringMinerImpl.populateFileContents(repository, parentCommit2, filePathsBefore2, fileContentsBefore, repositoryDirectoriesBefore);
        }
        Set<String> filePathsCurrent = new HashSet<>();
        filePathsCurrent.addAll(filePathsCurrent1);
        filePathsCurrent.addAll(filePathsCurrent2);
        GitHistoryRefactoringMinerImpl.populateFileContents(repository, currentCommit, filePathsCurrent, fileContentsCurrent, repositoryDirectoriesCurrent);

        Map<String, String> fileContentsBeforeTrimmed = new HashMap<>(fileContentsBefore);
        Map<String, String> fileContentsCurrentTrimmed = new HashMap<>(fileContentsCurrent);
        List<Refactoring> renamedModuleRefactorings = new ArrayList<>();
        List<MoveSourceFolderRefactoring> moveSourceFolderRefactorings = GitHistoryRefactoringMinerImpl.processIdenticalFiles(fileContentsBeforeTrimmed, fileContentsCurrentTrimmed, renamedFilesHint, false, repositoryDirectoriesBefore, repositoryDirectoriesCurrent, renamedModuleRefactorings);
        long commitTime = currentCommit.getCommitTime();
        long authoredTime = currentCommit.getAuthorIdent().getWhen().getTime() / 1000L;
        String commitAuthorName = currentCommit.getAuthorIdent().getName();
        return new CommitModel(parentCommit1.getId().getName(), repositoryDirectoriesBefore, fileContentsBefore, fileContentsBeforeTrimmed, repositoryDirectoriesCurrent, fileContentsCurrent, fileContentsCurrentTrimmed, renamedFilesHint, moveSourceFolderRefactorings, renamedModuleRefactorings,
        		commitTime, authoredTime, commitAuthorName);
    }
    /*
    private static final String REPOS = System.getProperty("user.dir") + "/oracle/commits";
    protected void populateWithGitHubAPIAndSaveFiles(Repository repository, String commitId) throws IOException, InterruptedException {
    	Set<String> repositoryDirectoriesBefore = ConcurrentHashMap.newKeySet();
		Set<String> repositoryDirectoriesCurrent = ConcurrentHashMap.newKeySet();
		Map<String, String> fileContentsBefore = new ConcurrentHashMap<String, String>();
		Map<String, String> fileContentsCurrent = new ConcurrentHashMap<String, String>();
		Map<String, String> renamedFilesHint = new ConcurrentHashMap<String, String>();
		GitHistoryRefactoringMinerImpl.populateWithLocalRepositoryAndSaveFiles(repository, commitId,
				fileContentsBefore, fileContentsCurrent, renamedFilesHint, repositoryDirectoriesBefore, repositoryDirectoriesCurrent, new File(REPOS));
    }
    */

    /**
     * For a merge commit, checks whether the tracked code element exists unchanged in a parent other than the first one.
     * In that case, the element was brought in by the merged branch, and its history continues in the commits of that branch.
     * Comparing only against the first parent would wrongly consider the element as added or moved from another file,
     * triggering an expensive analysis of the entire (usually very large) merge commit.
     *
     * @param commitId         the commit under analysis
     * @param filePath         the file containing the code element in the commit under analysis
     * @param existsUnchanged  tests whether the code element exists unchanged in the model of a parent commit
     * @return true if commitId is a merge commit and the code element exists unchanged in a non-first parent
     */
    protected boolean existsInNonFirstParent(String commitId, String filePath, java.util.function.BiPredicate<UMLModel, Version> existsUnchanged) throws Exception {
        List<String> parentIds = gitRepository.getParentIds(commitId);
        for (int i = 1; i < parentIds.size(); i++) {
            String parentId = parentIds.get(i);
            UMLModel parentModel = getUMLModel(parentId, Collections.singleton(filePath));
            if (parentModel != null && existsUnchanged.test(parentModel, gitRepository.getVersion(parentId))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The same check for a non-first parent that does not have the file of the code element, but has it in another source folder,
     * because one of the branches moved it.
     */
    protected boolean existsInOtherFolderOfNonFirstParent(String commitId, BaseCodeElement element, java.util.function.BiPredicate<UMLModel, Version> existsUnchanged) throws Exception {
        List<String> parentIds = gitRepository.getParentIds(commitId);
        for (int i = 1; i < parentIds.size(); i++) {
            String parentId = parentIds.get(i);
            if (getBlobId(parentId, element.getFilePath()) != null)
                continue;
            String path = fileInOtherSourceFolder(parentId, element);
            if (path != null && existsUnchanged.test(getUMLModel(parentId, Collections.singleton(path)), gitRepository.getVersion(parentId)))
                return true;
        }
        return false;
    }

    /** The commit among the given ones, newest first, that moved the file of the element from another source folder, or null. */
    protected SourceFolderMove sourceFolderMove(List<String> commits, BaseCodeElement element) throws Exception {
        String filePath = element.getFilePath();
        for (String commitId : commits) {
            List<String> parentIds = gitRepository.getParentIds(commitId);
            boolean added = true;
            for (String parentId : parentIds)
                added &= getBlobId(parentId, filePath) == null;
            if (!added)
                continue;
            String pathBefore = parentIds.isEmpty() ? null : fileInOtherSourceFolder(parentIds.get(0), element);
            if (pathBefore == null || getBlobId(commitId, pathBefore) != null)
                return null;
            return new SourceFolderMove(pathBefore, getUMLModel(parentIds.get(0), Collections.singleton(pathBefore)), gitRepository.getVersion(parentIds.get(0)),
                    filePath, getUMLModel(commitId, Collections.singleton(filePath)), gitRepository.getVersion(commitId));
        }
        return null;
    }

    /**
     * For a merge commit whose file differs from the first parent, the model and the version of a non-first parent that does
     * not have the file of the code element, but has the same content in another source folder; null if there is none.
     */
    protected Pair<UMLModel, Version> identicalFileInOtherFolderOfNonFirstParent(String commitId, BaseCodeElement element) throws Exception {
        List<String> parentIds = gitRepository.getParentIds(commitId);
        if (parentIds.size() < 2)
            return null;
        ObjectId blobId = getBlobId(commitId, element.getFilePath());
        if (blobId == null || blobId.equals(getBlobId(parentIds.get(0), element.getFilePath())))
            return null;
        for (String parentId : parentIds.subList(1, parentIds.size())) {
            if (getBlobId(parentId, element.getFilePath()) != null)
                continue;
            String path = fileInOtherSourceFolder(parentId, element);
            if (path != null && blobId.equals(getBlobId(parentId, path)))
                return Pair.of(getUMLModel(parentId, Collections.singleton(path)), gitRepository.getVersion(parentId));
        }
        return null;
    }

    private String fileInOtherSourceFolder(String commitId, BaseCodeElement element) throws IOException {
        String pathInSourceFolder = SourceFolderMove.pathInSourceFolder(element);
        if (pathInSourceFolder == null)
            return null;
        List<String> paths = new ArrayList<>();
        try (RevWalk walk = new GraftRevWalk(repository); TreeWalk treeWalk = new TreeWalk(repository)) {
            treeWalk.addTree(walk.parseCommit(ObjectId.fromString(commitId)).getTree());
            treeWalk.setRecursive(true);
            treeWalk.setFilter(PathSuffixFilter.create(pathInSourceFolder));
            while (treeWalk.next())
                paths.add(treeWalk.getPathString());
        }
        return SourceFolderMove.fileInOtherSourceFolder(paths, element);
    }

    /**
     * For a merge commit, checks whether the content of the file differs from the first parent,
     * but is identical to the content of the file in another parent.
     */
    protected boolean fileUnchangedOnlyInNonFirstParent(String commitId, String filePath) throws IOException {
        List<String> parentIds = gitRepository.getParentIds(commitId);
        if (parentIds.size() < 2) {
            return false;
        }
        ObjectId blobId = getBlobId(commitId, filePath);
        if (blobId == null || blobId.equals(getBlobId(parentIds.get(0), filePath))) {
            return false;
        }
        for (int i = 1; i < parentIds.size(); i++) {
            if (blobId.equals(getBlobId(parentIds.get(i), filePath))) {
                return true;
            }
        }
        return false;
    }

    private ObjectId getBlobId(String commitId, String filePath) throws IOException {
        try (RevWalk walk = new GraftRevWalk(repository)) {
            RevCommit revCommit = walk.parseCommit(ObjectId.fromString(commitId));
            try (TreeWalk treeWalk = TreeWalk.forPath(repository, filePath, revCommit.getTree())) {
                return treeWalk != null ? treeWalk.getObjectId(0) : null;
            }
        }
    }
}
