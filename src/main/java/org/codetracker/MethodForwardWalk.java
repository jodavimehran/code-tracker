package org.codetracker;

import gr.uom.java.xmi.LocationInfo;
import gr.uom.java.xmi.UMLAnonymousClass;
import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLOperation;
import gr.uom.java.xmi.VariableDeclarationContainer;
import gr.uom.java.xmi.decomposition.UMLOperationBodyMapper;
import gr.uom.java.xmi.diff.CodeRange;
import gr.uom.java.xmi.diff.MoveSourceFolderRefactoring;
import gr.uom.java.xmi.diff.UMLClassBaseDiff;
import gr.uom.java.xmi.diff.UMLModelDiff;
import org.apache.commons.lang3.tuple.Pair;
import org.codetracker.api.History;
import org.codetracker.api.Version;
import org.codetracker.change.ChangeFactory;
import org.codetracker.element.Method;
import org.refactoringminer.api.Refactoring;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Forward method tracking (docs/forward-tracking-spike.md, sections 5 and 9): from the method at a past commit to the end commit.
 * <p>
 * Backward tracking steps the commit list of a file newest first and maps the method it looks for at each commit to the
 * method it looks for next ({@link MethodBackwardStep}). Forward steps the same list oldest first and inverts that map: at
 * each commit, a method of the commit is a successor of a method forward follows when backward's step from it leads to
 * that method. Forward keeps every lineage the inverse allows; a lineage ends in the history when its method is in the
 * end commit. A lineage that a later merge drops (backward follows the merge's other parent) therefore never reaches it.
 * The history is then built by running backward's steps of those lineages, newest first, as backward does. When the method has
 * several descendants in the end commit (for example, pushed down into several subclasses), the history is a tree.
 * <p>
 * When no lineage reaches the end commit because the method was deleted before it, the history is backward's from right before
 * the deletion, and ends with a removal at the commit that deletes the method. A removal means that no successor of the method
 * was found in that commit: a move that backward's step does not match is also reported as one.
 */
final class MethodForwardWalk {

    /** What the walk reads: commit lists, file versions and backward's step, online from git or locally from the oracle cache. */
    interface Source {
        /** {@code git log <commitId> -- <filePath>}, newest first, as backward lists it, keeping only {@code sinceCommitId} and the commits that descend from it. */
        List<String> log(String commitId, String filePath, String sinceCommitId) throws Exception;

        /** The oldest commit on the ancestry path from {@code startCommitId} to {@code endCommitId} that deletes {@code filePath} against its first parent; null if none. */
        String firstDeletion(String startCommitId, String endCommitId, String filePath) throws Exception;

        /**
         * The merges on the ancestry path from {@code startCommitId} to {@code endCommitId} that do not have the file of the method,
         * while a parent other than the first has it, and that change it in another source folder; oldest first.
         */
        List<MergeIntoOtherFolder> mergesIntoOtherFolder(String startCommitId, String endCommitId, Method method) throws Exception;

        /** The commit before the merge that moved the file of the method to its source folder, as backward finds it; null if there is none. */
        SourceFolderMove sourceFolderMove(String mergeCommitId, Method inMerge) throws Exception;

        String parentId(String commitId) throws Exception;

        /** The parents of a merge other than its first; empty for other commits, and when the source does not know them. */
        default List<String> otherParentIds(String commitId) throws Exception {
            return Collections.emptyList();
        }

        Version version(String commitId) throws Exception;

        /** The file at the commit; a model without classes when the commit does not have it. */
        UMLModel model(String commitId, String filePath) throws Exception;

        /** The file at the commit's first parent; a model without classes when the parent does not have it. */
        UMLModel parentModel(String commitId, String filePath) throws Exception;

        /** The content of the file at the commit, or at its first parent; null when that version does not have the file. */
        String content(String commitId, String filePath, boolean parent) throws Exception;

        AbstractTracker.CommitModel commitModel(String commitId) throws Exception;

        /** Backward's step at the commit, from the method of that commit, recorded in the given change history. */
        MethodBackwardStep backwardStep(MethodTrackerChangeHistory changeHistory, Method method, String commitId, HistoryImpl.HistoryReportImpl historyReport) throws Exception;
    }

    /** A merge that takes a file from another source folder of a parent other than its first, and the path of the file in the merge. */
    static final class MergeIntoOtherFolder {
        final String commitId;
        final String parentId;
        final String filePath;

        MergeIntoOtherFolder(String commitId, String parentId, String filePath) {
            this.commitId = commitId;
            this.parentId = parentId;
            this.filePath = filePath;
        }
    }

    /** A step of backward that a lineage takes: at the commit, from the method of that commit. The previous link is older. */
    private static final class Link {
        private final String commitId;
        private final Method method;
        private final Link previous;

        private Link(String commitId, Method method, Link previous) {
            this.commitId = commitId;
            this.method = method;
            this.previous = previous;
        }
    }

    /** A method followed forward: its version as last seen, whether the last stepped commit holds it, and its steps. */
    private static final class Lineage {
        private final Method method;
        private final boolean present;
        private final Link links;

        private Lineage(Method method, boolean present, Link links) {
            this.method = method;
            this.present = present;
            this.links = links;
        }

        private String key() {
            return key(method);
        }

        private static String key(Method method) {
            return method.getFilePath() + "|" + method.getIdentifierIgnoringVersion();
        }
    }

    /**
     * A graph that records what is written to it, to write it again to another graph: the calls made from outside, in order,
     * as the graph makes its own inner calls when they are written again.
     */
    private static final class RecordingChangeHistory extends org.codetracker.ChangeHistory<Method> {
        private final List<Consumer<org.codetracker.ChangeHistory<Method>>> writes = new ArrayList<>();
        private int depth;

        private void record(Consumer<org.codetracker.ChangeHistory<Method>> write, Runnable here) {
            if (depth == 0)
                writes.add(write);
            depth++;
            try {
                here.run();
            }
            finally {
                depth--;
            }
        }

        @Override
        public void addChange(Method leftSide, Method rightSide, ChangeFactory changeFactory) {
            record(graph -> graph.addChange(leftSide, rightSide, changeFactory), () -> super.addChange(leftSide, rightSide, changeFactory));
        }

        @Override
        public Method addNode(Method codeElement) {
            record(graph -> graph.addNode(codeElement), () -> super.addNode(codeElement));
            return codeElement;
        }

        @Override
        public void connectRelatedNodes() {
            record(org.codetracker.ChangeHistory::connectRelatedNodes, super::connectRelatedNodes);
        }

        @Override
        public void handleRemoved(Method leftSide, Method rightSide) {
            record(graph -> graph.handleRemoved(leftSide, rightSide), () -> super.handleRemoved(leftSide, rightSide));
        }

        @Override
        public void handleAdd(Method leftSide, Method rightSide) {
            record(graph -> graph.handleAdd(leftSide, rightSide), () -> super.handleAdd(leftSide, rightSide));
        }

        @Override
        public void handleAdd(Method leftSide, Method rightSide, String comment) {
            record(graph -> graph.handleAdd(leftSide, rightSide, comment), () -> super.handleAdd(leftSide, rightSide, comment));
        }
    }

    /** Backward's step at a commit, run on a scratch history: its result, what it wrote to the graph and what it counted. */
    private static final class RecordedStep {
        private final MethodBackwardStep step;
        private final RecordingChangeHistory graph;
        private final HistoryImpl.HistoryReportImpl report;

        private RecordedStep(MethodBackwardStep step, RecordingChangeHistory graph, HistoryImpl.HistoryReportImpl report) {
            this.step = step;
            this.graph = graph;
            this.report = report;
        }
    }

    /** The prefix of the keys under which the chase carries the lines of watched methods, which no lineage key has. */
    private static final String WATCHED = "\u0000watched ";

    /** A commit without a successor of a method that its first parent has, in the file that the lineage {@code entry} entered at a commit. */
    private static final class Removal {
        private final String commitId;
        private final Method method;
        private final Lineage entry;
        private final String sinceCommitId;

        private Removal(String commitId, Method method, Lineage entry, String sinceCommitId) {
            this.commitId = commitId;
            this.method = method;
            this.entry = entry;
            this.sinceCommitId = sinceCommitId;
        }
    }

    /** A file that was followed: the lineage that entered it, and the commit where it did. */
    private static final class FollowedFile {
        private final Lineage entry;
        private final String sinceCommitId;

        private FollowedFile(Lineage entry, String sinceCommitId) {
            this.entry = entry;
            this.sinceCommitId = sinceCommitId;
        }
    }

    /** The lineages of one file after its list: those still in the file, and those that left it at a commit. */
    private static final class Chase {
        private final Map<String, Lineage> inFile = new LinkedHashMap<>();
        private final List<Lineage> moved = new ArrayList<>();
        private final List<Removal> removals = new ArrayList<>();
        /** The present lineages whose method was last seen before a skipped commit, with the last commit skipped. */
        private final Map<String, String> skippedSince = new HashMap<>();
        /** The file at the last commit stepped, skipped or not; null when that commit does not have it. */
        private String content;
    }

    private final Source source;
    private final String endCommitId;
    private final MethodTrackerChangeHistory changeHistory;
    private final HistoryImpl.HistoryReportImpl historyReport = new HistoryImpl.HistoryReportImpl();
    private final Map<String, RecordedStep> steps = new HashMap<>();
    private final Map<String, UMLModel> models = new HashMap<>();
    private final Map<String, List<Method>> successors = new HashMap<>();
    /** The keys of {@link #successors} without any because backward follows another parent of the merge, which is not a removal. */
    private final Set<String> inNonFirstParent = new HashSet<>();
    /** The removals met while following the files, in that order. */
    private final List<Removal> removals = new ArrayList<>();
    /** The files followed so far, in that order. */
    private final List<FollowedFile> followedFiles = new ArrayList<>();
    /** Whether a step of backward followed another source folder of a non-first parent of a merge. */
    private boolean metOtherFolder;
    private final UntouchedMethodCheck untouchedMethodCheck = new UntouchedMethodCheck();

    MethodForwardWalk(Source source, String endCommitId, MethodTrackerChangeHistory changeHistory) {
        this.source = source;
        this.endCommitId = endCommitId;
        this.changeHistory = changeHistory;
    }

    /** Tracks from the method of the start commit, found in {@code startModel}, the file at the start commit. */
    History<Method> track(Method start, UMLModel startModel) throws Exception {
        String startCommitId = start.getVersion().getId();
        models.put(startCommitId + "|" + start.getFilePath(), startModel);
        MethodBackwardStep introduction = step(start, startCommitId);
        //added by the commit, or by a refactoring such as Extract Method, which links it only to an added node
        boolean introduced = introduction.getKind() == MethodBackwardStep.Kind.ADDED || introduction.getKind() == MethodBackwardStep.Kind.INITIAL_COMMIT
                || (introduction.getKind() == MethodBackwardStep.Kind.REFACTORED && introduction.getLeftMethods().stream().allMatch(Method::isAdded));
        if (!introduced)
            throw new IllegalStateException("backward does not introduce " + start.getName() + " in the start commit " + startCommitId + ": " + introduction.getKind());
        Lineage entry = new Lineage(start, true, new Link(startCommitId, start, null));
        List<Lineage> ends = followFile(entry, startCommitId);
        if (ends.isEmpty() || metOtherFolder)
            followMergesIntoOtherFolder(ends);
        return ends.isEmpty() ? removedHistory(start) : history(ends);
    }

    /** The history up to the last removal: of the lineage that backward's own list of the file, from the parent of the removal, gives. */
    private History<Method> removedHistory(Method start) throws Exception {
        List<Removal> newestFirst = new ArrayList<>(removals);
        Collections.reverse(newestFirst);
        Map<String, Long> times = new HashMap<>();
        for (Removal removal : newestFirst)
            times.put(removal.commitId, source.version(removal.commitId).getTime());
        newestFirst.sort((first, second) -> Long.compare(times.get(second.commitId), times.get(first.commitId)));
        for (Removal removal : newestFirst) {
            String filePath = removal.entry.method.getFilePath();
            Chase chase = exactChase(removal.entry, removal.sinceCommitId, removal.commitId);
            Lineage lineage = chase.inFile.get(Lineage.key(removal.method));
            if (lineage == null || !lineage.present)
                continue;
            Method last = seenLast(lineage, chase, filePath).method;
            Method before = Method.of(last.getUmlOperation(), source.version(source.parentId(removal.commitId)));
            write(before, lineage.links, new HashSet<>());
            changeHistory.get().connectRelatedNodes();
            changeHistory.get().handleRemoved(before, Method.of(last.getUmlOperation(), source.version(removal.commitId)));
            return new HistoryImpl<>(changeHistory.get().getCompleteGraph(), historyReport);
        }
        throw new IllegalStateException("no lineage of " + start.getName() + " reaches the end commit " + endCommitId + " or a commit that deletes it");
    }

    /**
     * Follows the lineages that a merge takes from another source folder of a parent other than its first. The list of the old
     * file from the end commit does not have the commits of that parent's branch, as neither the merge nor its first parent has the
     * file. Adds the lineages that reach the end commit to the given ones.
     */
    private void followMergesIntoOtherFolder(List<Lineage> ends) throws Exception {
        //the files that the merges lead to are followed too, and may be taken to yet another folder
        for (int i = 0; i < followedFiles.size(); i++) {
            Lineage entry = followedFiles.get(i).entry;
            String sinceCommitId = followedFiles.get(i).sinceCommitId;
            for (MergeIntoOtherFolder merge : source.mergesIntoOtherFolder(sinceCommitId, endCommitId, entry.method)) {
                Chase chase = chase(entry, sinceCommitId, source.log(merge.parentId, entry.method.getFilePath(), sinceCommitId), false);
                for (Lineage lineage : chase.inFile.values()) {
                    if (!lineage.present)
                        continue;
                    Method inMerge = SourceFolderMove.getIdenticalMethod(model(merge.commitId, merge.filePath, false), source.version(merge.commitId), lineage.method);
                    if (inMerge == null || verify(lineage.method, merge.commitId, Collections.singletonList(inMerge)).isEmpty())
                        continue;
                    for (Lineage end : followFile(new Lineage(inMerge, true, new Link(merge.commitId, inMerge, lineage.links)), merge.commitId))
                        if (ends.stream().noneMatch(other -> other.key().equals(end.key())))
                            ends.add(end);
                }
            }
        }
    }

    /**
     * Follows a lineage in its file from the commit where it entered the file (section 5): the list from the end commit, the
     * exact list of the file once a lineage leaves it (step 3), or the list before the file's deletion (step 4).
     *
     * @return the lineages that reach the end commit
     */
    private List<Lineage> followFile(Lineage entry, String sinceCommitId) throws Exception {
        followedFiles.add(new FollowedFile(entry, sinceCommitId));
        String filePath = entry.method.getFilePath();
        Chase chase = chase(entry, sinceCommitId, source.log(endCommitId, filePath, sinceCommitId), true);
        removals.addAll(chase.removals);
        if (chase.moved.isEmpty() && chase.inFile.values().stream().noneMatch(lineage -> lineage.present)) {
            String deletion = source.firstDeletion(sinceCommitId, endCommitId, filePath);
            if (deletion != null) {
                List<String> list = new ArrayList<>();
                list.add(deletion);
                for (String commitId : source.log(source.parentId(deletion), filePath, sinceCommitId))
                    if (!commitId.equals(deletion))
                        list.add(commitId);
                chase = chase(entry, sinceCommitId, list, true);
                removals.addAll(chase.removals);
            }
        }
        List<Lineage> ends = new ArrayList<>();
        for (Lineage lineage : chase.inFile.values())
            if (lineage.present)
                ends.add(seenLast(lineage, chase, filePath));
        for (Lineage moved : chase.moved) {
            Lineage exact = exactLineageInFile(entry, sinceCommitId, moved.links);
            if (exact == null)
                continue;
            Lineage relinked = new Lineage(moved.method, true, new Link(moved.links.commitId, moved.links.method, exact.links));
            ends.addAll(followFile(relinked, moved.links.commitId));
        }
        return ends;
    }

    /**
     * Step 3: the lineage in the file before it left at the commit of {@code moveLink}, chased again on backward's own list of
     * the file, from the parent of that commit. It is the lineage whose method backward's step of the move leads to.
     */
    private Lineage exactLineageInFile(Lineage entry, String sinceCommitId, Link moveLink) throws Exception {
        MethodBackwardStep move = step(moveLink.method, moveLink.commitId);
        Chase chase = exactChase(entry, sinceCommitId, moveLink.commitId);
        for (Method left : move.getLeftMethods()) {
            Lineage lineage = chase.inFile.get(Lineage.key(left));
            if (lineage != null && lineage.present)
                return lineage;
        }
        return null;
    }

    /** The lineages of the file right before the commit where the method leaves it, on backward's own list of the file from there. */
    private Chase exactChase(Lineage entry, String sinceCommitId, String leavingCommitId) throws Exception {
        return chase(entry, sinceCommitId, source.log(source.parentId(leavingCommitId), entry.method.getFilePath(), sinceCommitId), false);
    }

    /**
     * Steps the list oldest first, from the lineage that entered the file at {@code sinceCommitId}. With {@code untilLeft}, it
     * stops once a lineage has left the file and no lineage is in the file any more: the later commits of a list from the end
     * commit change the file after the method left it, and backward's own list of the file (step 3) ends before them.
     */
    private Chase chase(Lineage entry, String sinceCommitId, List<String> list, boolean untilLeft) throws Exception {
        String filePath = entry.method.getFilePath();
        Chase chase = new Chase();
        //an empty list says nothing about the file at the end commit (git dropped its history), so the method is not known to be there
        chase.inFile.put(entry.key(), list.isEmpty() ? new Lineage(entry.method, false, entry.links) : entry);
        //the lines of the present lineages' methods in the last version read, so that the commits that touch none of them are not parsed
        Map<String, UntouchedMethodCheck.Carried> carried = new HashMap<>();
        chase.content = source.content(sinceCommitId, filePath, false);
        UMLModel entryModel = models.get(sinceCommitId + "|" + filePath);
        if (entryModel != null && !list.isEmpty()) {
            Method inEntryModel = AbstractTracker.getMethod(entryModel, source.version(sinceCommitId), entry.method::equalIdentifierIgnoringVersion);
            UntouchedMethodCheck.Carried lines = inEntryModel == null ? null : UntouchedMethodCheck.carry(inEntryModel, entryModel, chase.content);
            if (lines != null)
                carried.put(entry.key(), lines);
        }
        for (int i = list.size() - 1; i >= 0; i--) {
            String commitId = list.get(i);
            if (commitId.equals(sinceCommitId))
                continue;
            Map<String, UntouchedMethodCheck.Carried> skipped = skip(chase, carried, commitId, filePath);
            chase.content = source.content(commitId, filePath, false);
            if (skipped != null) {
                //NO CHANGE for every lineage, as the models would give
                carried = skipped;
                for (Lineage lineage : chase.inFile.values())
                    if (lineage.present)
                        chase.skippedSince.put(lineage.key(), commitId);
                continue;
            }
            Version version = source.version(commitId);
            UMLModel rightModel = model(commitId, filePath, false);
            UMLModel leftModel = model(commitId, filePath, true);
            Version parentVersion = source.version(source.parentId(commitId));
            Map<String, Lineage> next = new LinkedHashMap<>();
            for (Lineage lineage : chase.inFile.values()) {
                Method inCommit = AbstractTracker.getMethod(rightModel, version, lineage.method::equalIdentifierIgnoringVersion);
                Method inParent = AbstractTracker.getMethod(leftModel, parentVersion, lineage.method::equalIdentifierIgnoringVersion);
                if (inCommit != null && inParent != null) {
                    //NO CHANGE, apart from type parameters or annotations that backward's step records (the identity leaves out type parameters)
                    Link links = lineage.links;
                    if (changedTypeParametersOrAnnotations(inParent, inCommit)) {
                        MethodBackwardStep step = step(inCommit, commitId);
                        if (step.stops() || !Lineage.key(step.getCurrent()).equals(lineage.key()))
                            continue;
                        links = new Link(commitId, inCommit, links);
                    }
                    keep(next, new Lineage(inCommit, true, links));
                }
                else if (inCommit == null && inParent == null) {
                    //NOT IN THIS LINE OF COMMITS
                    keep(next, new Lineage(lineage.method, false, lineage.links));
                }
                else if (inCommit != null) {
                    //BROUGHT BY THE COMMIT: backward's step must keep following it (for example, the merge rule)
                    MethodBackwardStep step = step(inCommit, commitId);
                    if (!step.stops() && Lineage.key(step.getCurrent()).equals(lineage.key()))
                        keep(next, new Lineage(inCommit, true, lineage.links));
                }
                else {
                    //CHANGED, MOVED OR REMOVED BY THE COMMIT
                    keep(next, new Lineage(lineage.method, false, lineage.links));
                    List<Method> successors = successors(inParent, commitId, rightModel, leftModel);
                    if (successors.isEmpty() && !inNonFirstParent.contains(successorsKey(inParent, commitId)) && !removedBefore(chase, inParent, commitId))
                        chase.removals.add(new Removal(commitId, inParent, entry, sinceCommitId));
                    for (Method successor : successors) {
                        Lineage changed = new Lineage(successor, true, new Link(commitId, successor, lineage.links));
                        if (successor.getFilePath().equals(filePath))
                            keep(next, changed);
                        else
                            chase.moved.add(changed);
                    }
                }
            }
            chase.inFile.clear();
            chase.inFile.putAll(next);
            chase.skippedSince.clear();
            carried = carry(next, rightModel, commitId, filePath);
            if (untilLeft && !chase.moved.isEmpty() && next.values().stream().noneMatch(lineage -> lineage.present))
                break;
        }
        return chase;
    }

    /**
     * Whether the commit is a merge that only brings an earlier removal of the same method, made on the side branch: another
     * parent of the merge already lacks it. The removal is then credited to the commit of the side branch.
     */
    private boolean removedBefore(Chase chase, Method method, String commitId) throws Exception {
        if (chase.removals.stream().noneMatch(removal -> Lineage.key(removal.method).equals(Lineage.key(method))))
            return false;
        for (String parentId : source.otherParentIds(commitId))
            if (AbstractTracker.getMethod(source.model(parentId, method.getFilePath()), source.version(parentId), method::equalIdentifierIgnoringVersion) == null)
                return true;
        return false;
    }

    /**
     * The lineage with its method as the last commit of the chase that has it gives it: a lineage kept through skipped commits
     * holds the method of an earlier version, with other lines, so the last skipped commit is parsed for it.
     */
    private Lineage seenLast(Lineage lineage, Chase chase, String filePath) throws Exception {
        String commitId = chase.skippedSince.get(lineage.key());
        if (commitId == null)
            return lineage;
        Method method = AbstractTracker.getMethod(model(commitId, filePath, false), source.version(commitId), lineage.method::equalIdentifierIgnoringVersion);
        if (method == null)
            throw new IllegalStateException("the commit " + commitId + ", skipped as leaving " + lineage.key() + " alone, does not have it");
        return new Lineage(method, true, lineage.links);
    }

    /**
     * What the chase carries to the next commit when it may skip the commit without parsing: the diff of the file leaves alone
     * every present lineage's method and every watched method (both ways, {@link UntouchedMethodCheck#skipForward}), and writes
     * no name of a lineage that is not present. Such a lineage comes back only where the commit has its method (backward's step
     * then follows it, for example into the other parent of a merge), which the commit can give only by changing the lines of a
     * method with its name, watched since the last parsed commit, or by writing its name. The parent may already have the method
     * when it is not the last commit stepped, but one of another branch that did not remove it: then the diff between these two
     * writes the name. Null if the commit must be parsed.
     */
    private Map<String, UntouchedMethodCheck.Carried> skip(Chase chase, Map<String, UntouchedMethodCheck.Carried> carried, String commitId, String filePath) throws Exception {
        for (Lineage lineage : chase.inFile.values())
            if (lineage.present && !carried.containsKey(lineage.key()))
                return null;
        Set<String> notPresentNames = notPresentNames(chase.inFile);
        String commitContent = source.content(commitId, filePath, false);
        String parentContent = source.content(commitId, filePath, true);
        if (commitContent == null || parentContent == null || untouchedMethodCheck.writesName(parentContent, commitContent, notPresentNames))
            return null;
        if (!notPresentNames.isEmpty() && (chase.content == null || untouchedMethodCheck.writesName(chase.content, parentContent, notPresentNames)))
            return null;
        Map<String, UntouchedMethodCheck.Carried> skipped = new HashMap<>();
        for (Map.Entry<String, UntouchedMethodCheck.Carried> lines : carried.entrySet()) {
            UntouchedMethodCheck.Carried next = lines.getValue() == null ? null : untouchedMethodCheck.skipForward(lines.getValue(), parentContent, commitContent);
            if (next == null)
                return null;
            skipped.put(lines.getKey(), next);
        }
        return skipped;
    }

    private static Set<String> notPresentNames(Map<String, Lineage> lineages) {
        Set<String> names = new HashSet<>();
        for (Lineage lineage : lineages.values())
            if (!lineage.present)
                names.add(lineage.method.getUmlOperation().getName());
        return names;
    }

    /**
     * The lines of the present lineages' methods in the commit just stepped, for those that the check can follow, and of the
     * watched methods: the other methods named as a lineage that is not present, under keys of their own. A watched method
     * that the check cannot follow is carried as null, so that no commit is skipped until the next parse.
     */
    private Map<String, UntouchedMethodCheck.Carried> carry(Map<String, Lineage> lineages, UMLModel rightModel, String commitId, String filePath) throws Exception {
        Map<String, UntouchedMethodCheck.Carried> carried = new HashMap<>();
        String content = null;
        for (Lineage lineage : lineages.values()) {
            if (!lineage.present)
                continue;
            if (content == null)
                content = source.content(commitId, filePath, false);
            UntouchedMethodCheck.Carried lines = UntouchedMethodCheck.carry(lineage.method, rightModel, content);
            if (lines != null)
                carried.put(lineage.key(), lines);
        }
        Set<String> notPresentNames = notPresentNames(lineages);
        if (notPresentNames.isEmpty())
            return carried;
        //the containers that AbstractTracker.getMethod looks up
        List<VariableDeclarationContainer> containers = new ArrayList<>();
        for (UMLClass clazz : rightModel.getClassList()) {
            for (UMLAnonymousClass anonymousClass : clazz.getAnonymousClassList())
                containers.addAll(anonymousClass.getOperations());
            containers.addAll(clazz.getOperations());
            containers.addAll(clazz.getInitializers());
        }
        if (content == null)
            content = source.content(commitId, filePath, false);
        Version version = source.version(commitId);
        for (VariableDeclarationContainer container : containers) {
            if (!notPresentNames.contains(container.getName()))
                continue;
            //by identity, not by the operations' equality, which leaves out the body (a C function's variants may share a signature)
            Method method = Method.of(container, version);
            Lineage lineage = lineages.get(Lineage.key(method));
            if (lineage == null || !lineage.present)
                carried.put(WATCHED + carried.size(), UntouchedMethodCheck.carry(method, rightModel, content));
        }
        return carried;
    }

    /**
     * Two lineages with the same method after the same commit are the same lineage, as backward's map is a function; keeps the
     * first, unless only the later one holds the method in this commit.
     */
    private static void keep(Map<String, Lineage> lineages, Lineage lineage) {
        Lineage kept = lineages.get(lineage.key());
        if (kept == null || (!kept.present && lineage.present))
            lineages.put(lineage.key(), lineage);
    }

    /**
     * The methods of the commit whose backward step leads to the method of the parent; cached, as the file may be chased again
     * (step 3, or the list before the file's deletion) over the same commits.
     */
    private List<Method> successors(Method leftMethod, String commitId, UMLModel rightModel, UMLModel leftModel) throws Exception {
        String key = successorsKey(leftMethod, commitId);
        List<Method> result = successors.get(key);
        if (result == null) {
            result = proposeSuccessors(leftMethod, commitId, rightModel, leftModel);
            successors.put(key, result);
        }
        return result;
    }

    private static String successorsKey(Method leftMethod, String commitId) {
        return commitId + "|" + Lineage.key(leftMethod);
    }

    /**
     * The methods of the commit whose backward step leads to the method of the parent: proposed from the same file, then from
     * the diff of the file, then from files moved unchanged to another source folder, then from files renamed as modules, then from
     * the diff of the commit.
     */
    private List<Method> proposeSuccessors(Method leftMethod, String commitId, UMLModel rightModel, UMLModel leftModel) throws Exception {
        Version version = source.version(commitId);
        //SAME METHOD WITH ANOTHER BODY, DOCUMENTATION, ANNOTATIONS OR TYPE PARAMETERS
        List<Method> inFile = methods(rightModel, version, method ->
                method.equalIdentifierIgnoringVersionAndAnnotation(leftMethod) || method.equalIdentifierIgnoringVersionAndDocumentAndBody(leftMethod));
        List<Method> verified = verify(leftMethod, commitId, inFile);
        if (!verified.isEmpty())
            return verified;
        //A MERGE WHOSE NON-FIRST PARENT HAS THE METHOD OF THE FILE, before the commit model, which a merge can make huge (linux 53a2ebaa)
        if (inNonFirstParent(inFile, commitId)) {
            inNonFirstParent.add(successorsKey(leftMethod, commitId));
            return Collections.emptyList();
        }
        //A MERGE WHOSE NON-FIRST PARENT HAS A METHOD THE DIFF OF THE FILE PROPOSES, for example with another signature (linux b2aaf8f7)
        String filePath = leftMethod.getFilePath();
        UMLModel freshLeft = source.parentModel(commitId, filePath);
        UMLModel freshRight = source.model(commitId, filePath);
        List<Method> proposedInFile = proposed(leftMethod, freshLeft.diff(freshRight), freshRight, version);
        List<Method> verifiedInFile = verify(leftMethod, commitId, proposedInFile);
        if (verifiedInFile.isEmpty() && inNonFirstParent(proposedInFile, commitId)) {
            inNonFirstParent.add(successorsKey(leftMethod, commitId));
            return Collections.emptyList();
        }
        //THE SAME SIGNATURE IN A FILE THE COMMIT ADDS: the method moved, while its old file may get a lookalike (junit4 078e45b)
        AbstractTracker.CommitModel commitModel = source.commitModel(commitId);
        String name = leftMethod.getUmlOperation().getName();
        List<Method> inAddedFiles = new ArrayList<>();
        //files moved unchanged to another source folder are left out: they cannot hold a method moved by the commit
        for (Map.Entry<String, String> file : commitModel.fileContentsCurrentTrimmed.entrySet()) {
            if (!commitModel.fileContentsBeforeOriginal.containsKey(file.getKey()) && file.getValue().contains(name + "("))
                inAddedFiles.addAll(methods(source.model(commitId, file.getKey()), version, method -> sameSignature(method, leftMethod)));
        }
        verified = verify(leftMethod, commitId, inAddedFiles);
        if (!verified.isEmpty())
            return verified;
        //THE DIFF OF THE FILE
        if (!verifiedInFile.isEmpty())
            return verifiedInFile;
        //FILES MOVED UNCHANGED TO ANOTHER SOURCE FOLDER, LEFT OUT OF THE DIFF OF THE COMMIT
        verified = verify(leftMethod, commitId, movedSourceFolder(leftMethod, commitModel, commitId, version));
        if (!verified.isEmpty())
            return verified;
        //FILES RENAMED WITH ONLY COMMENTS CHANGED, LEFT OUT OF THE DIFF OF THE COMMIT: the renamed modules that backward's step 5 matches (linux 8b759b84)
        verified = verify(leftMethod, commitId, renamedModule(leftMethod, commitModel, commitId, version));
        if (!verified.isEmpty())
            return verified;
        //THE DIFF OF THE COMMIT, keeping the classes of the file the method's file became, as backward keeps those of the method's file
        String rightFilePath = commitModel.renamedFilesHint.getOrDefault(filePath, filePath);
        Pair<UMLModel, UMLModel> modelPair = AbstractTracker.getUMLModelPair(commitModel, rightFilePath, fileName -> true, false);
        return verify(leftMethod, commitId, proposed(leftMethod, modelPair.getLeft().diff(modelPair.getRight()), modelPair.getRight(), version));
    }

    /** Whether backward's step from one of the methods follows a non-first parent of the merge: the lineage of the first parent then ends here. */
    private boolean inNonFirstParent(List<Method> methods, String commitId) throws Exception {
        for (Method method : methods) {
            MethodBackwardStep.Kind kind = step(method, commitId).getKind();
            if (kind == MethodBackwardStep.Kind.IN_NON_FIRST_PARENT || kind == MethodBackwardStep.Kind.IN_OTHER_FOLDER_OF_NON_FIRST_PARENT)
                return true;
        }
        return false;
    }

    /** Keeps the candidates whose backward step leads to the method of the parent. */
    private List<Method> verify(Method leftMethod, String commitId, List<Method> candidates) throws Exception {
        List<Method> verified = new ArrayList<>();
        String leftKey = Lineage.key(leftMethod);
        for (Method candidate : candidates) {
            MethodBackwardStep step = step(candidate, commitId);
            boolean leadsToLeft = step.stops()
                    ? step.getLeftMethods().stream().anyMatch(left -> !left.isAdded() && Lineage.key(left).equals(leftKey))
                    : Lineage.key(step.getCurrent()).equals(leftKey);
            if (leadsToLeft && !verified.contains(candidate))
                verified.add(candidate);
        }
        return verified;
    }

    /** The methods of the child model that the diff relates to the method of the parent, by its refactorings and body mappers. */
    private static List<Method> proposed(Method leftMethod, UMLModelDiff modelDiff, UMLModel rightModel, Version version) throws Exception {
        LocationInfo left = leftMethod.getUmlOperation().getLocationInfo();
        Set<CodeRange> rightRanges = new LinkedHashSet<>();
        for (Refactoring refactoring : modelDiff.getRefactorings()) {
            if (refactoring.leftSide().stream().anyMatch(range -> isDeclarationOf(range, left))) {
                for (CodeRange range : refactoring.rightSide())
                    if (range.getCodeElementType() == LocationInfo.CodeElementType.METHOD_DECLARATION)
                        rightRanges.add(range);
            }
        }
        for (UMLClassBaseDiff classDiff : AbstractTracker.getAllClassesDiff(modelDiff)) {
            for (UMLOperationBodyMapper mapper : classDiff.getOperationBodyMapperList()) {
                if (mapper.getContainer1() != null && mapper.getContainer2() != null && sameLocation(mapper.getContainer1().getLocationInfo(), left))
                    rightRanges.add(mapper.getContainer2().codeRange());
            }
        }
        List<Method> candidates = new ArrayList<>();
        for (CodeRange range : rightRanges) {
            Method candidate = AbstractTracker.getMethod(rightModel, version, method -> isDeclarationOf(range, method.getUmlOperation().getLocationInfo()));
            if (candidate != null && !candidates.contains(candidate))
                candidates.add(candidate);
        }
        return candidates;
    }

    /** The methods with the same signature in the file that the method's file became, when the commit renames or moves it as a module. */
    private List<Method> renamedModule(Method leftMethod, AbstractTracker.CommitModel commitModel, String commitId, Version version) throws Exception {
        String filePath = leftMethod.getFilePath();
        for (Refactoring refactoring : commitModel.renamedModuleRefactorings) {
            switch (refactoring.getRefactoringType()) {
                case RENAME_CLASS:
                case MOVE_CLASS:
                case MOVE_RENAME_CLASS:
                    if (refactoring.getInvolvedClassesBeforeRefactoring().stream().anyMatch(file -> file.getLeft().equals(filePath))) {
                        Set<String> renamedFilePaths = new LinkedHashSet<>();
                        refactoring.getInvolvedClassesAfterRefactoring().forEach(file -> renamedFilePaths.add(file.getLeft()));
                        List<Method> candidates = new ArrayList<>();
                        for (String renamedFilePath : renamedFilePaths)
                            candidates.addAll(methods(source.model(commitId, renamedFilePath), version, method -> sameSignature(method, leftMethod)));
                        return candidates;
                    }
                    break;
                default:
                    break;
            }
        }
        return Collections.emptyList();
    }

    /** The method with the same name and lines in the file that the method's file was moved to, unchanged, with its source folder. */
    private List<Method> movedSourceFolder(Method leftMethod, AbstractTracker.CommitModel commitModel, String commitId, Version version) throws Exception {
        LocationInfo left = leftMethod.getUmlOperation().getLocationInfo();
        List<MoveSourceFolderRefactoring> moves = new ArrayList<>(commitModel.moveSourceFolderRefactorings);
        for (Refactoring refactoring : commitModel.renamedModuleRefactorings)
            if (refactoring instanceof MoveSourceFolderRefactoring)
                moves.add((MoveSourceFolderRefactoring) refactoring);
        for (MoveSourceFolderRefactoring move : moves) {
            for (Map.Entry<String, String> identicalPath : move.getIdenticalFilePaths().entrySet()) {
                if (identicalPath.getKey().equals(left.getFilePath())) {
                    return methods(source.model(commitId, identicalPath.getValue()), version, method ->
                            method.getUmlOperation().getName().equals(leftMethod.getUmlOperation().getName())
                            && method.getUmlOperation().getLocationInfo().getStartLine() == left.getStartLine()
                            && method.getUmlOperation().getLocationInfo().getEndLine() == left.getEndLine());
                }
            }
        }
        return Collections.emptyList();
    }

    private static boolean changedTypeParametersOrAnnotations(Method leftMethod, Method rightMethod) {
        if (leftMethod.getUmlOperation() instanceof UMLOperation && rightMethod.getUmlOperation() instanceof UMLOperation) {
            UMLOperation leftOperation = (UMLOperation) leftMethod.getUmlOperation();
            UMLOperation rightOperation = (UMLOperation) rightMethod.getUmlOperation();
            return !leftOperation.getTypeParameters().equals(rightOperation.getTypeParameters()) || !leftOperation.getAnnotations().equals(rightOperation.getAnnotations());
        }
        return false;
    }

    private static boolean sameSignature(Method method, Method other) {
        if (method.getUmlOperation() instanceof UMLOperation && other.getUmlOperation() instanceof UMLOperation)
            return ((UMLOperation) method.getUmlOperation()).getName().equals(((UMLOperation) other.getUmlOperation()).getName())
                    && ((UMLOperation) method.getUmlOperation()).getParameterTypeList().equals(((UMLOperation) other.getUmlOperation()).getParameterTypeList());
        return false;
    }

    private static boolean isDeclarationOf(CodeRange range, LocationInfo location) {
        return range.getCodeElementType() == LocationInfo.CodeElementType.METHOD_DECLARATION
                && range.getFilePath().equals(location.getFilePath())
                && range.getStartOffset() == location.getStartOffset() && range.getEndOffset() == location.getEndOffset();
    }

    private static boolean sameLocation(LocationInfo first, LocationInfo second) {
        return first.getFilePath().equals(second.getFilePath()) && first.getStartOffset() == second.getStartOffset() && first.getEndOffset() == second.getEndOffset();
    }

    /** All methods of the model that satisfy the predicate. */
    private static List<Method> methods(UMLModel model, Version version, Predicate<Method> predicate) {
        List<Method> methods = new ArrayList<>();
        AbstractTracker.getMethod(model, version, method -> {
            if (predicate.test(method))
                methods.add(method);
            return false;
        });
        return methods;
    }

    /**
     * Backward's step at the commit from the method of that commit, on a scratch history that records what the step writes;
     * cached, as several lineages may ask for it, and the history replays it.
     */
    private MethodBackwardStep step(Method method, String commitId) throws Exception {
        return recordedStep(method, commitId).step;
    }

    private RecordedStep recordedStep(Method method, String commitId) throws Exception {
        String key = commitId + "|" + Lineage.key(method);
        RecordedStep recorded = steps.get(key);
        if (recorded == null) {
            RecordingChangeHistory graph = new RecordingChangeHistory();
            MethodTrackerChangeHistory scratch = new MethodTrackerChangeHistory(method.getUmlOperation().getName(), method.getUmlOperation().getLocationInfo().getStartLine(), graph);
            HistoryImpl.HistoryReportImpl report = new HistoryImpl.HistoryReportImpl();
            recorded = new RecordedStep(source.backwardStep(scratch, method, commitId, report), graph, report);
            steps.put(key, recorded);
            metOtherFolder |= recorded.step.getKind() == MethodBackwardStep.Kind.IN_OTHER_FOLDER_OF_NON_FIRST_PARENT;
        }
        return recorded;
    }

    /** The file at the commit or at its first parent, parsed once for all lineages. */
    private UMLModel model(String commitId, String filePath, boolean parent) throws Exception {
        String key = (parent ? "parent|" : "") + commitId + "|" + filePath;
        UMLModel model = models.get(key);
        if (model == null) {
            model = parent ? source.parentModel(commitId, filePath) : source.model(commitId, filePath);
            models.put(key, model);
        }
        return model;
    }

    /**
     * Writes the backward steps of the lineages, newest first, as backward does, and adds their methods of the end commit. A method
     * with several descendants in the end commit gives a tree: the steps the lineages share are written once. Each step was run
     * when the walk verified it; what it wrote to its scratch graph is written again here, as the step reads nothing of the graph.
     */
    private History<Method> history(List<Lineage> ends) throws Exception {
        Version endVersion = source.version(endCommitId);
        Set<String> run = new HashSet<>();
        for (Lineage end : ends)
            write(Method.of(end.method.getUmlOperation(), endVersion), end.links, run);
        changeHistory.get().connectRelatedNodes();
        return new HistoryImpl<>(changeHistory.get().getCompleteGraph(), historyReport);
    }

    /** Writes the last method of a lineage and backward's steps of its links that are not in {@code run} yet. */
    private void write(Method last, Link links, Set<String> run) throws Exception {
        changeHistory.get().addNode(last);
        for (Link link = links; link != null; link = link.previous) {
            if (run.add(link.commitId + "|" + Lineage.key(link.method))) {
                RecordedStep recorded = recordedStep(link.method, link.commitId);
                for (Consumer<org.codetracker.ChangeHistory<Method>> write : recorded.graph.writes)
                    write.accept(changeHistory.get());
                if (recorded.step.getKind() == MethodBackwardStep.Kind.IN_OTHER_FOLDER_OF_NON_FIRST_PARENT) {
                    SourceFolderMove move = source.sourceFolderMove(link.commitId, link.method);
                    if (move != null)
                        move.addTo(changeHistory.get(), link.method);
                }
                count(recorded.report);
            }
        }
    }

    /** Adds the counts of a step's report to the history's report, as if the step had been run on it. */
    private void count(HistoryImpl.HistoryReportImpl report) {
        for (int i = 0; i < report.getAnalysedCommits(); i++)
            historyReport.analysedCommitsPlusPlus();
        for (int i = 0; i < report.getStep2(); i++)
            historyReport.step2PlusPlus();
        for (int i = 0; i < report.getStep3(); i++)
            historyReport.step3PlusPlus();
        for (int i = 0; i < report.getStep4(); i++)
            historyReport.step4PlusPlus();
        for (int i = 0; i < report.getStep5(); i++)
            historyReport.step5PlusPlus();
    }
}
