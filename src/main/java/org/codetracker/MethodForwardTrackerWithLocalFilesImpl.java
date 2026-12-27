package org.codetracker;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.MoveSourceFolderRefactoring;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.refactoringminer.api.Refactoring;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Forward method tracking on the oracle cache, as {@link MethodTrackerWithLocalFilesImpl} does backward: commits come from
 * {@code oracle/commits}, and the answers of the commit list queries come from
 * {@code src/test/resources/method-forward/<repository>.json}, recorded from the online source.
 */
public class MethodForwardTrackerWithLocalFilesImpl implements MethodTracker {
    /** The recorded answers of one repository: query kind, then query, then answer. */
    public static final TypeReference<Map<String, Map<String, Object>>> RECORDED = new TypeReference<Map<String, Map<String, Object>>>() {};
    static final String LOG = "log";
    static final String FIRST_DELETION = "firstDeletion";
    static final String MERGES_INTO_OTHER_FOLDER = "mergesIntoOtherFolder";
    static final String FILE_HISTORY = "fileHistory";

    private final String cloneURL;
    private final String startCommitId;
    private final String endCommitId;
    private final String filePath;
    private final MethodTrackerChangeHistory changeHistory;
    private final MethodTrackerWithLocalFilesImpl backward;

    public MethodForwardTrackerWithLocalFilesImpl(String cloneURL, String startCommitId, String endCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        if (endCommitId == null)
            throw new IllegalArgumentException("The local cache has no HEAD: forward tracking with local files needs an end commit");
        this.cloneURL = cloneURL;
        this.startCommitId = startCommitId;
        this.endCommitId = endCommitId;
        this.filePath = filePath;
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
        this.backward = new CachingBackward(cloneURL, startCommitId, filePath, methodName, methodDeclarationLineNumber);
    }

    /**
     * Backward's local tracker reading each cached commit once per walk: forward runs backward's step at a commit for several
     * candidates and again to build the history, and each run would load the whole commit. Backward's step adds the moved
     * class to a commit's source folder moves; each read gives them back as loaded, so every step sees what a fresh load gives.
     */
    static final class CachingBackward extends MethodTrackerWithLocalFilesImpl {
        private final Map<String, CommitModel> commitModels = new HashMap<>();
        private final Map<String, List<Integer>> movedClassCounts = new HashMap<>();
        private final Map<String, CommitModel> lightCommitModels = new HashMap<>();
        private final Map<List<Object>, UMLModel> lightModels = new ConcurrentHashMap<>();

        CachingBackward(String cloneURL, String startCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
            super(cloneURL, startCommitId, filePath, methodName, methodDeclarationLineNumber);
        }

        @Override
        public CommitModel getCommitModel(String commitId) throws Exception {
            CommitModel commitModel = commitModels.get(commitId);
            if (commitModel == null) {
                commitModel = super.getCommitModel(commitId);
                commitModels.put(commitId, commitModel);
                List<Integer> counts = new ArrayList<>();
                for (MoveSourceFolderRefactoring move : sourceFolderMoves(commitModel))
                    counts.add(move.getMovedClassesToAnotherSourceFolder().size());
                movedClassCounts.put(commitId, counts);
            }
            else {
                List<MoveSourceFolderRefactoring> moves = sourceFolderMoves(commitModel);
                List<Integer> counts = movedClassCounts.get(commitId);
                for (int i = 0; i < moves.size(); i++) {
                    List<?> moved = moves.get(i).getMovedClassesToAnotherSourceFolder();
                    moved.subList(counts.get(i), moved.size()).clear();
                }
            }
            return commitModel;
        }

        private static List<MoveSourceFolderRefactoring> sourceFolderMoves(CommitModel commitModel) {
            List<MoveSourceFolderRefactoring> moves = new ArrayList<>();
            if (commitModel.moveSourceFolderRefactorings != null)
                moves.addAll(commitModel.moveSourceFolderRefactorings);
            if (commitModel.renamedModuleRefactorings != null)
                for (Refactoring refactoring : commitModel.renamedModuleRefactorings)
                    if (refactoring instanceof MoveSourceFolderRefactoring)
                        moves.add((MoveSourceFolderRefactoring) refactoring);
            return moves;
        }

        @Override
        public CommitModel getLightCommitModel(String commitId, String currentMethodFilePath) throws Exception {
            String key = commitId + "|" + currentMethodFilePath;
            CommitModel commitModel = lightCommitModels.get(key);
            if (commitModel == null && !lightCommitModels.containsKey(key)) {
                commitModel = super.getLightCommitModel(commitId, currentMethodFilePath);
                lightCommitModels.put(key, commitModel);
            }
            return commitModel;
        }

        /**
         * One model per file version, read by the walk, its diffs and backward's steps, also by the commit after the version,
         * whose parent it is. The directories are part of the key: a cache entry has those that RefactoringMiner listed for the
         * commit, which may differ between the two commits, and a diff looks up moved classes in them.
         */
        @Override
        protected UMLModel lightModel(CommitModel lightCommitModel, String commitId, String filePath, boolean parent) throws Exception {
            List<Object> key = List.of(parent ? lightCommitModel.parentCommitId : commitId, filePath,
                    parent ? lightCommitModel.repositoryDirectoriesBefore : lightCommitModel.repositoryDirectoriesCurrent);
            UMLModel model = lightModels.get(key);
            if (model == null) {
                model = super.lightModel(lightCommitModel, commitId, filePath, parent);
                lightModels.put(key, model);
            }
            return model;
        }
    }

    static String repositoryName(String cloneURL) {
        return cloneURL.substring(cloneURL.lastIndexOf('/') + 1, cloneURL.lastIndexOf('.'));
    }

    static File recordedAnswers(String cloneURL) {
        return new File(System.getProperty("user.dir") + "/src/test/resources/method-forward/" + repositoryName(cloneURL) + ".json");
    }

    @Override
    public History<Method> track() throws Exception {
        Map<String, Map<String, Object>> recorded = new ObjectMapper().readValue(recordedAnswers(cloneURL), RECORDED);
        LocalSource source = new LocalSource(recorded);
        UMLModel model = source.model(startCommitId, filePath);
        Method method = AbstractTracker.getMethod(model, source.version(startCommitId), changeHistory::isStartMethod);
        if (method == null) {
            throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
        }
        return new MethodForwardWalk(source, endCommitId, changeHistory).track(method, model);
    }

    static String logQuery(String commitId, String filePath, String sinceCommitId) {
        return commitId + "|" + filePath + "|" + sinceCommitId;
    }

    static String firstDeletionQuery(String startCommitId, String endCommitId, String filePath) {
        return startCommitId + "|" + endCommitId + "|" + filePath;
    }

    static String fileHistoryQuery(String commitId, String filePath) {
        return commitId + "|" + filePath;
    }

    private class LocalSource implements MethodForwardWalk.Source {
        private final Map<String, Map<String, Object>> recorded;

        private LocalSource(Map<String, Map<String, Object>> recorded) {
            this.recorded = recorded;
        }

        private Object answer(String kind, String query) {
            Map<String, Object> answers = recorded.get(kind);
            if (answers == null || !answers.containsKey(query))
                throw new IllegalStateException("no recorded answer for " + kind + " " + query + " in " + recordedAnswers(cloneURL));
            return answers.get(query);
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<String> log(String commitId, String filePath, String sinceCommitId) {
            return (List<String>) answer(LOG, logQuery(commitId, filePath, sinceCommitId));
        }

        @Override
        public String firstDeletion(String startCommitId, String endCommitId, String filePath) {
            String deletion = (String) answer(FIRST_DELETION, firstDeletionQuery(startCommitId, endCommitId, filePath));
            return deletion.isEmpty() ? null : deletion;
        }

        @Override
        @SuppressWarnings("unchecked")
        public List<MethodForwardWalk.MergeIntoOtherFolder> mergesIntoOtherFolder(String startCommitId, String endCommitId, Method method) {
            List<MethodForwardWalk.MergeIntoOtherFolder> merges = new ArrayList<>();
            for (List<String> merge : (List<List<String>>) answer(MERGES_INTO_OTHER_FOLDER, firstDeletionQuery(startCommitId, endCommitId, method.getFilePath())))
                merges.add(new MethodForwardWalk.MergeIntoOtherFolder(merge.get(0), merge.get(1), merge.get(2)));
            return merges;
        }

        @Override
        @SuppressWarnings("unchecked")
        public SourceFolderMove sourceFolderMove(String mergeCommitId, Method inMerge) throws Exception {
            return backward.sourceFolderMove((List<String>) answer(FILE_HISTORY, fileHistoryQuery(parentId(mergeCommitId), inMerge.getFilePath())), inMerge);
        }

        /** The cached commit, read for the given file; never fetched, so that a missing commit fails the tracking. */
        private AbstractTracker.CommitModel cached(String commitId, String filePath) throws Exception {
            AbstractTracker.CommitModel commitModel = backward.getLightCommitModel(commitId, filePath);
            if (commitModel == null)
                throw new IllegalStateException("commit " + commitId + " is not in the oracle cache");
            return commitModel;
        }

        @Override
        public String parentId(String commitId) throws Exception {
            return cached(commitId, filePath).parentCommitId;
        }

        @Override
        public Version version(String commitId) {
            return new VersionImpl(commitId, 0, 0, "");
        }

        @Override
        public UMLModel model(String commitId, String filePath) throws Exception {
            AbstractTracker.CommitModel commitModel = cached(commitId, filePath);
            return backward.lightModel(commitModel, commitId, filePath, false);
        }

        @Override
        public UMLModel parentModel(String commitId, String filePath) throws Exception {
            AbstractTracker.CommitModel commitModel = cached(commitId, filePath);
            return backward.lightModel(commitModel, commitId, filePath, true);
        }

        @Override
        public String content(String commitId, String filePath, boolean parent) throws Exception {
            AbstractTracker.CommitModel commitModel = cached(commitId, filePath);
            return (parent ? commitModel.fileContentsBeforeOriginal : commitModel.fileContentsCurrentOriginal).get(filePath);
        }

        @Override
        public AbstractTracker.CommitModel commitModel(String commitId) throws Exception {
            cached(commitId, filePath);
            return backward.getCommitModel(commitId);
        }

        @Override
        public MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method method, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception {
            cached(commitId, method.getFilePath());
            return backward.backwardStep(changeHistory, method, method.getFilePath(), commitId, historyReport);
        }
    }
}
