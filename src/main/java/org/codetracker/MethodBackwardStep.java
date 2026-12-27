package org.codetracker;

import org.codetracker.element.Method;

import java.util.Collections;
import java.util.Set;

/**
 * What one step of backward method tracking did at a commit, for the method looked up in that commit: the step of
 * {@link MethodTrackerImpl#track()} and {@link MethodTrackerWithLocalFilesImpl#track()}. Forward method tracking runs
 * the same step to verify a successor it proposes.
 */
public final class MethodBackwardStep {
    public enum Kind {
        /** The method is not in the commit; backward goes on with its next commit. */
        ABSENT(false),
        /** The commit has no parent, so it added the method; backward stops. */
        INITIAL_COMMIT(true),
        /** The method is in the parent, ignoring annotations; annotation and type parameter changes are recorded; backward goes on. */
        NO_CHANGE(false),
        /** A merge commit whose non-first parent has the method; nothing is recorded; backward goes on. */
        IN_NON_FIRST_PARENT(false),
        /**
         * A merge commit whose non-first parent has the method in another source folder; no change is recorded and that
         * version is queued; backward stops.
         */
        IN_OTHER_FOLDER_OF_NON_FIRST_PARENT(true),
        /** A body or documentation change is recorded; backward goes on with the parent's method. */
        BODY_OR_DOCUMENTATION_CHANGE(false),
        /** A refactoring or container change is recorded and its methods in the parent are queued; backward stops. */
        REFACTORED(true),
        /** The commit added the method; backward stops. */
        ADDED(true),
        /** The method is in the commit, but no earlier version and no addition was found; backward goes on. */
        UNRESOLVED(false);

        private final boolean stops;

        Kind(boolean stops) {
            this.stops = stops;
        }
    }

    private final Kind kind;
    private final Method current;
    private final Set<Method> leftMethods;

    MethodBackwardStep(Kind kind, Method current, Set<Method> leftMethods) {
        this.kind = kind;
        this.current = current;
        this.leftMethods = leftMethods;
    }

    static MethodBackwardStep goOn(Kind kind, Method current, Method leftMethod) {
        return new MethodBackwardStep(kind, current, leftMethod == null ? Collections.emptySet() : Collections.singleton(leftMethod));
    }

    static MethodBackwardStep stop(Kind kind, Set<Method> leftMethods) {
        return new MethodBackwardStep(kind, null, leftMethods);
    }

    public Kind getKind() {
        return kind;
    }

    /** Whether backward stops stepping the commits of its current list. */
    public boolean stops() {
        return kind.stops;
    }

    /** The method backward looks up in its next commit; null when it stops. */
    public Method getCurrent() {
        return current;
    }

    /** The method's versions in the parent commit that this step linked to it; empty when there are none. */
    public Set<Method> getLeftMethods() {
        return leftMethods;
    }
}
