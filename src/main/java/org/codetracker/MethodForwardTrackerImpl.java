package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.element.Method;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;

/** Forward method tracking: from the method at a past commit up to an end commit (see {@link MethodForwardWalk}). */
public class MethodForwardTrackerImpl implements MethodTracker {
    private final Repository repository;
    private final String startCommitId;
    private final String endCommitId;
    private final String filePath;
    private final MethodTrackerChangeHistory changeHistory;

    public MethodForwardTrackerImpl(Repository repository, String startCommitId, String endCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        this.repository = repository;
        this.startCommitId = startCommitId;
        this.endCommitId = resolve(repository, endCommitId == null ? Constants.HEAD : endCommitId);
        this.filePath = filePath;
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
    }

    private static String resolve(Repository repository, String commitId) {
        try {
            ObjectId commit = repository.resolve(commitId + "^{commit}");
            if (commit == null)
                throw new IllegalArgumentException("The end commit " + commitId + " does not exist in " + repository);
            return commit.getName();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The id of the commit where tracking ends, resolved when the tracker is built. */
    public String getEndCommitId() {
        return endCommitId;
    }

    @Override
    public History<Method> track() throws Exception {
        return track(new MethodForwardGitSource(repository, startCommitId, filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber()));
    }

    /** Tracks with the given source, for example one that records what the walk reads. */
    History<Method> track(MethodForwardWalk.Source source) throws Exception {
        String start = repository.resolve(startCommitId).getName();
        UMLModel model = source.model(start, filePath);
        Method method = AbstractTracker.getMethod(model, source.version(start), changeHistory::isStartMethod);
        if (method == null) {
            throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
        }
        return new MethodForwardWalk(source, endCommitId, changeHistory).track(method, model);
    }
}
