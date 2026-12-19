package org.codetracker;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import gr.uom.java.xmi.UMLModel;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.api.Version;
import org.codetracker.element.Method;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import java.io.File;
import java.util.List;
import java.util.Map;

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

    private final String cloneURL;
    private final String startCommitId;
    private final String endCommitId;
    private final String filePath;
    private final MethodTrackerChangeHistory changeHistory;
    private final MethodTrackerWithLocalFilesImpl backward;

    public MethodForwardTrackerWithLocalFilesImpl(String cloneURL, String startCommitId, String endCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        this.cloneURL = cloneURL;
        this.startCommitId = startCommitId;
        this.endCommitId = endCommitId;
        this.filePath = filePath;
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
        this.backward = new MethodTrackerWithLocalFilesImpl(cloneURL, startCommitId, filePath, methodName, methodDeclarationLineNumber);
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
        return new MethodForwardWalk(source, endCommitId, changeHistory).track(method);
    }

    static String logQuery(String commitId, String filePath, String sinceCommitId) {
        return commitId + "|" + filePath + "|" + sinceCommitId;
    }

    static String firstDeletionQuery(String startCommitId, String endCommitId, String filePath) {
        return startCommitId + "|" + endCommitId + "|" + filePath;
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
            UMLModel model = GitHistoryRefactoringMinerImpl.createModel(commitModel.fileContentsCurrentOriginal, commitModel.repositoryDirectoriesCurrent);
            model.setPartial(true);
            return model;
        }

        @Override
        public UMLModel parentModel(String commitId, String filePath) throws Exception {
            AbstractTracker.CommitModel commitModel = cached(commitId, filePath);
            UMLModel model = GitHistoryRefactoringMinerImpl.createModel(commitModel.fileContentsBeforeOriginal, commitModel.repositoryDirectoriesBefore);
            model.setPartial(true);
            return model;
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
