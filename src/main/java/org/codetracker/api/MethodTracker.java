package org.codetracker.api;

import org.eclipse.jgit.lib.Repository;
import org.codetracker.MethodForwardTrackerImpl;
import org.codetracker.MethodForwardTrackerWithLocalFilesImpl;
import org.codetracker.MethodTrackerImpl;
import org.codetracker.MethodTrackerWithLocalFilesImpl;
import org.codetracker.element.Method;

public interface MethodTracker extends CodeTracker {

    History<Method> track() throws Exception;
    default History.HistoryInfo<Method> blame() throws Exception{
        throw new UnsupportedOperationException();
    }

    class Builder {
        private Repository repository;
        private String gitURL;
        private String startCommitId;
        private String endCommitId;
        private String filePath;
        private String methodName;
        private int methodDeclarationLineNumber;

        public Builder repository(Repository repository) {
            this.repository = repository;
            return this;
        }

        public Builder gitURL(String gitURL) {
            this.gitURL = gitURL;
            return this;
        }

        public Builder startCommitId(String startCommitId) {
            this.startCommitId = startCommitId;
            return this;
        }

        /**
         * The commit where forward tracking ends; only used by {@link #buildForward()}, where it is optional and defaults to the
         * {@code HEAD} of the repository when the tracker is built, and by {@link #buildForwardWithLocalFiles()}, which needs it.
         */
        public Builder endCommitId(String endCommitId) {
            this.endCommitId = endCommitId;
            return this;
        }

        public Builder filePath(String filePath) {
            this.filePath = filePath;
            return this;
        }

        public Builder methodName(String methodName) {
            this.methodName = methodName;
            return this;
        }

        public Builder methodDeclarationLineNumber(int methodDeclarationLineNumber) {
            this.methodDeclarationLineNumber = methodDeclarationLineNumber;
            return this;
        }

        private void checkInput() {

        }

        public MethodTracker build() {
            checkInput();
            return new MethodTrackerImpl(repository, startCommitId, filePath, methodName, methodDeclarationLineNumber);
        }

        public MethodTracker buildWithLocalFiles() {
            checkInput();
            return new MethodTrackerWithLocalFilesImpl(gitURL, startCommitId, filePath, methodName, methodDeclarationLineNumber);
        }

        /**
         * Tracks the method found at {@code startCommitId} forward, up to {@code endCommitId}. If the method is deleted before it,
         * the history ends with a removed change at the commit in which no successor of the method was found.
         */
        public MethodTracker buildForward() {
            checkInput();
            return new MethodForwardTrackerImpl(repository, startCommitId, endCommitId, filePath, methodName, methodDeclarationLineNumber);
        }

        /** As {@link #buildForward()}, reading commits from the local oracle cache. */
        public MethodTracker buildForwardWithLocalFiles() {
            checkInput();
            return new MethodForwardTrackerWithLocalFilesImpl(gitURL, startCommitId, endCommitId, filePath, methodName, methodDeclarationLineNumber);
        }
    }
}
