package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.codetracker.util.GraftRevWalk;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What forward method tracking reads from a git repository, with backward's online step ({@link MethodTrackerImpl}). */
class MethodForwardGitSource implements MethodForwardWalk.Source {
    private final Repository repository;
    private final MethodTrackerImpl backward;
    private final Map<String, Set<String>> descendants = new HashMap<>();

    MethodForwardGitSource(Repository repository, MethodTrackerImpl backward) {
        this.repository = repository;
        this.backward = backward;
    }

    @Override
    public List<String> log(String commitId, String filePath, String sinceCommitId) throws Exception {
        List<String> commits;
        try (Git git = new Git(repository)) {
            commits = BaseTracker.getCommits(repository, commitId, filePath, git);
        }
        Set<String> descendantsOfSince = descendants(sinceCommitId, commitId);
        List<String> kept = new ArrayList<>();
        for (String commit : commits)
            if (descendantsOfSince.contains(commit))
                kept.add(commit);
        return kept;
    }

    @Override
    public String firstDeletion(String startCommitId, String endCommitId, String filePath) throws Exception {
        Set<String> onPath = descendants(startCommitId, endCommitId);
        try (RevWalk walk = new GraftRevWalk(repository)) {
            for (RevCommit commit : oldestFirst(walk, startCommitId, endCommitId)) {
                if (!onPath.contains(commit.getName()) || commit.getParentCount() == 0)
                    continue;
                RevCommit parent = walk.parseCommit(commit.getParent(0));
                if (TreeWalk.forPath(repository, filePath, parent.getTree()) != null && TreeWalk.forPath(repository, filePath, commit.getTree()) == null)
                    return commit.getName();
            }
        }
        return null;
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
    public Version version(String commitId) {
        return backward.gitRepository.getVersion(commitId);
    }

    @Override
    public UMLModel model(String commitId, String filePath) throws Exception {
        return BaseTracker.getUMLModel(repository, commitId, Collections.singleton(filePath));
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
        return "0".equals(versionId) ? null : UntouchedMethodCheck.content(repository, versionId, filePath);
    }

    @Override
    public boolean merge(String commitId) throws Exception {
        try (RevWalk walk = new GraftRevWalk(repository)) {
            return walk.parseCommit(repository.resolve(commitId)).getParentCount() > 1;
        }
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
