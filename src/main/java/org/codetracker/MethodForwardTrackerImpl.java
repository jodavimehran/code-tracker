package org.codetracker;

import gr.uom.java.xmi.UMLModel;
import org.codetracker.api.CodeElementNotFoundException;
import org.codetracker.api.History;
import org.codetracker.api.MethodTracker;
import org.codetracker.element.Method;
import org.eclipse.jgit.lib.Repository;

import java.util.Collections;

/** Forward method tracking: from the method at a past commit up to an end commit (see {@link MethodForwardWalk}). */
public class MethodForwardTrackerImpl implements MethodTracker {
    private final Repository repository;
    private final String startCommitId;
    private final String endCommitId;
    private final String filePath;
    private final MethodTrackerChangeHistory changeHistory;
    private final MethodTrackerImpl backward;

    public MethodForwardTrackerImpl(Repository repository, String startCommitId, String endCommitId, String filePath, String methodName, int methodDeclarationLineNumber) {
        this.repository = repository;
        this.startCommitId = startCommitId;
        this.endCommitId = endCommitId;
        this.filePath = filePath;
        this.changeHistory = new MethodTrackerChangeHistory(methodName, methodDeclarationLineNumber);
        this.backward = new MethodTrackerImpl(repository, startCommitId, filePath, methodName, methodDeclarationLineNumber);
    }

    @Override
    public History<Method> track() throws Exception {
        return track(new MethodForwardGitSource(repository, backward));
    }

    /** Tracks with the given source, for example one that records what the walk reads. */
    History<Method> track(MethodForwardWalk.Source source) throws Exception {
        String start = repository.resolve(startCommitId).getName();
        String end = repository.resolve(endCommitId).getName();
        UMLModel model = source.model(start, filePath);
        Method method = AbstractTracker.getMethod(model, source.version(start), changeHistory::isStartMethod);
        if (method == null) {
            throw new CodeElementNotFoundException(filePath, changeHistory.getMethodName(), changeHistory.getMethodDeclarationLineNumber());
        }
        return new MethodForwardWalk(source, end, changeHistory).track(method, model);
    }
}
