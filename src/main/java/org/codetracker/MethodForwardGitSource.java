package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.codetracker.util.GraftRevWalk;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.internal.storage.commitgraph.ChangedPathFilter;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.AndTreeFilter;
import org.eclipse.jgit.treewalk.filter.ChangedPathTreeFilter;
import org.eclipse.jgit.treewalk.filter.PathSuffixFilter;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** What forward method tracking reads from a git repository, with backward's online step ({@link MethodTrackerImpl}). */
class MethodForwardGitSource implements MethodForwardWalk.Source {
    private final Repository repository;
    private final MethodTrackerImpl backward;
    private final Map<String, Set<String>> descendants = new HashMap<>();
    /** One model per file version, read by the walk, its diffs and backward's steps. */
    private final Map<String, UMLModel> models = new ConcurrentHashMap<>();
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    MethodForwardGitSource(Repository repository, String startCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        this.repository = repository;
        this.backward = new MethodTrackerImpl(repository, startCommitId, filePath, methodName, methodDeclarationLineNumber) {
            @Override
            protected UMLModel getUMLModel(String commitId, Set<String> fileNames) throws Exception {
                return fileNames.size() == 1 ? model(commitId, fileNames.iterator().next()) : parse(commitId, fileNames);
            }
        };
    }

    @Override
    public List<String> log(String commitId, String filePath, String sinceCommitId) throws Exception {
        String since = repository.resolve(sinceCommitId).getName();
        List<String> commits = new ArrayList<>();
        Map<String, List<String>> children = new HashMap<>();
        boolean sinceInHistory = false;
        //one walk of the file's history gives the commits and, with the parents that git rewrites, those that descend from since
        try (RevWalk walk = fileHistory(commitId, filePath)) {
            for (RevCommit parent : walk.parseCommit(ObjectId.fromString(since)).getParents())
                walk.markUninteresting(walk.parseCommit(parent));
            for (RevCommit commit : walk) {
                if (commit.getName().equals(since)) {
                    sinceInHistory = true;
                    continue;
                }
                commits.add(commit.getName());
                for (RevCommit parent : commit.getParents())
                    children.computeIfAbsent(parent.getName(), id -> new ArrayList<>()).add(commit.getName());
            }
        }
        //git may simplify the file's history so that it leaves since out: then its descendants come from the whole history
        Set<String> descendantsOfSince = sinceInHistory ? reachable(since, children) : descendants(sinceCommitId, commitId);
        List<String> kept = new ArrayList<>();
        for (String commit : commits)
            if (descendantsOfSince.contains(commit))
                kept.add(commit);
        if (sinceInHistory)
            kept.add(since);
        return kept;
    }

    /** The commit and the commits that descend from it. */
    private static Set<String> reachable(String commitId, Map<String, List<String>> children) {
        Set<String> result = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.add(commitId);
        while (!pending.isEmpty()) {
            String commit = pending.remove();
            if (result.add(commit))
                pending.addAll(children.getOrDefault(commit, Collections.emptyList()));
        }
        return result;
    }

    /** A walk of the commits that change the file, from the tip, with the parents git rewrites to skip the others. */
    private RevWalk fileHistory(String tipCommitId, String filePath) throws Exception {
        RevWalk walk = new GraftRevWalk(repository);
        walk.setTreeFilter(ChangedPathTreeFilter.create(filePath));
        walk.setRevFilter(RevFilter.ALL);
        walk.markStart(walk.parseCommit(repository.resolve(tipCommitId)));
        return walk;
    }

    @Override
    public String firstDeletion(String startCommitId, String endCommitId, String filePath) throws Exception {
        Set<String> onPath = descendants(startCommitId, endCommitId);
        byte[] path = Constants.encode(filePath);
        try (RevWalk walk = new GraftRevWalk(repository)) {
            for (RevCommit commit : oldestFirst(walk, startCommitId, endCommitId)) {
                if (!onPath.contains(commit.getName()) || commit.getParentCount() == 0)
                    continue;
                //the commit-graph, if there is one, tells most of the commits that leave the file alone without reading trees
                ChangedPathFilter changedPaths = commit.getChangedPathFilter(walk);
                if (changedPaths != null && !changedPaths.maybeContains(path))
                    continue;
                RevCommit parent = walk.parseCommit(commit.getParent(0));
                if (TreeWalk.forPath(walk.getObjectReader(), filePath, commit.getTree()) == null && TreeWalk.forPath(walk.getObjectReader(), filePath, parent.getTree()) != null)
                    return commit.getName();
            }
        }
        return null;
    }

    @Override
    public List<MethodForwardWalk.MergeIntoOtherFolder> mergesIntoOtherFolder(String startCommitId, String endCommitId, Method method) throws Exception {
        String filePath = method.getFilePath();
        String pathInSourceFolder = SourceFolderMove.pathInSourceFolder(method);
        List<MethodForwardWalk.MergeIntoOtherFolder> merges = new ArrayList<>();
        if (pathInSourceFolder == null)
            return merges;
        Set<String> onPath = descendants(startCommitId, endCommitId);
        try (RevWalk walk = new GraftRevWalk(repository)) {
            for (RevCommit commit : oldestFirst(walk, startCommitId, endCommitId)) {
                if (!onPath.contains(commit.getName()) || commit.getParentCount() < 2 || TreeWalk.forPath(walk.getObjectReader(), filePath, commit.getTree()) != null)
                    continue;
                for (int i = 1; i < commit.getParentCount(); i++) {
                    if (onPath.contains(commit.getParent(i).getName()) && TreeWalk.forPath(walk.getObjectReader(), filePath, walk.parseCommit(commit.getParent(i)).getTree()) != null)
                        for (String path : changedPaths(walk, commit, pathInSourceFolder))
                            merges.add(new MethodForwardWalk.MergeIntoOtherFolder(commit.getName(), commit.getParent(i).getName(), path));
                }
            }
        }
        return merges;
    }

    /** The files of the commit with the given path in a source folder that are not the same in its first parent. */
    private static List<String> changedPaths(RevWalk walk, RevCommit commit, String pathInSourceFolder) throws Exception {
        List<String> paths = new ArrayList<>();
        try (TreeWalk treeWalk = new TreeWalk(walk.getObjectReader())) {
            treeWalk.addTree(commit.getTree());
            treeWalk.addTree(walk.parseCommit(commit.getParent(0)).getTree());
            treeWalk.setRecursive(true);
            treeWalk.setFilter(AndTreeFilter.create(TreeFilter.ANY_DIFF, PathSuffixFilter.create(pathInSourceFolder)));
            while (treeWalk.next())
                if (treeWalk.getRawMode(0) != 0 && ("/" + treeWalk.getPathString()).endsWith("/" + pathInSourceFolder))
                    paths.add(treeWalk.getPathString());
        }
        return paths;
    }

    @Override
    public SourceFolderMove sourceFolderMove(String mergeCommitId, Method inMerge) throws Exception {
        try (Git git = new Git(repository)) {
            return backward.sourceFolderMove(backward.getCommits(repository, parentId(mergeCommitId), inMerge.getFilePath(), git), inMerge);
        }
    }

    /** The commit and the commits between it and the tip that descend from it: the ancestry path, with both ends. */
    private Set<String> descendants(String commitId, String tipCommitId) throws Exception {
        String key = commitId + ".." + tipCommitId;
        Set<String> result = descendants.get(key);
        if (result == null) {
            result = new HashSet<>();
            result.add(repository.resolve(commitId).getName());
            try (RevWalk walk = new GraftRevWalk(repository)) {
                for (RevCommit commit : oldestFirst(walk, commitId, tipCommitId)) {
                    for (RevCommit parent : commit.getParents()) {
                        if (result.contains(parent.getName())) {
                            result.add(commit.getName());
                            break;
                        }
                    }
                }
            }
            descendants.put(key, result);
        }
        return result;
    }

    /** The commits reachable from the tip and not from the commit, parents before children. */
    private List<RevCommit> oldestFirst(RevWalk walk, String commitId, String tipCommitId) throws Exception {
        walk.sort(RevSort.TOPO, true);
        walk.sort(RevSort.REVERSE, true);
        walk.markStart(walk.parseCommit(repository.resolve(tipCommitId)));
        walk.markUninteresting(walk.parseCommit(repository.resolve(commitId)));
        List<RevCommit> commits = new ArrayList<>();
        for (RevCommit commit : walk)
            commits.add(commit);
        return commits;
    }

    @Override
    public String parentId(String commitId) {
        return backward.gitRepository.getParentId(commitId);
    }

    @Override
    public List<String> otherParentIds(String commitId) {
        List<String> parentIds = backward.gitRepository.getParentIds(commitId);
        return parentIds.size() < 2 ? Collections.emptyList() : parentIds.subList(1, parentIds.size());
    }

    @Override
    public Version version(String commitId) {
        return backward.gitRepository.getVersion(commitId);
    }

    @Override
    public UMLModel model(String commitId, String filePath) throws Exception {
        String key = commitId + "|" + filePath;
        UMLModel model = models.get(key);
        if (model == null) {
            model = parse(commitId, Collections.singleton(filePath));
            models.put(key, model);
        }
        return model;
    }

    /** Parses the files at the commit. */
    UMLModel parse(String commitId, Set<String> filePaths) throws Exception {
        return BaseTracker.getUMLModel(repository, commitId, filePaths);
    }

    @Override
    public UMLModel parentModel(String commitId, String filePath) throws Exception {
        String parentId = parentId(commitId);
        if ("0".equals(parentId)) {
            UMLModel model = GitHistoryRefactoringMinerImpl.createModel(Collections.emptyMap(), Collections.emptySet());
            model.setPartial(true);
            return model;
        }
        return model(parentId, filePath);
    }

    @Override
    public String content(String commitId, String filePath, boolean parent) throws Exception {
        String versionId = parent ? parentId(commitId) : commitId;
        return "0".equals(versionId) ? null : untouchedMethodCheck.content(repository, versionId, filePath);
    }

    @Override
    public AbstractTracker.CommitModel commitModel(String commitId) throws Exception {
        return backward.getCommitModel(commitId);
    }

    @Override
    public MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method method, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception {
        return backward.backwardStep(changeHistory, method, method.getFilePath(), commitId, historyReport);
    }
}
