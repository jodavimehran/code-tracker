# Spec: skip the commits whose diff does not touch the tracked method

Status: **approved 2026-12-20 with the developer's decisions: always on, no switch; margin 0.** Tier 4 (tracking behaviour; research-impacting if results change). Evidence: the online tracking performance spike on the Linux kernel (local branch `online-performance-spike`, not part of this change); the measurements used here are given in section 1, cited as "spike 3.5" (profiles) and "spike 3.6" (the diff probe).

## 1. Evidence

**Observed facts**
- F1. Online on Linux, parsing is 70–88% of the time of backward and forward method tracking; each processed commit parses the file twice, at the commit and at its first parent (`MethodTrackerImpl.backwardStep:87,100`; spike 3.5).
- F2. A probe compared, at every commit the backward tracker processes, "the diff of the file between the first parent and the commit does not touch the method" with the backward step's decision. With the rule of section 4.1 it found **0** commits where the diff says untouched but the step records a change: 13,812 steps of the 202 Java method oracle histories (local cache) and 4,383 steps of the 11 Linux functions (online, RM `9480b72a19`). The rule calls 63.0% (Java) and 94.7% (Linux) of the steps untouched (spike 3.6).
- F3. Without the container lines, the probe misses class and package renames (commons-lang `c6e8f706dc`, hibernate `8cf6a82397`); without the boundary deletions, a removed annotation (jgit `d88d5b94c6`) and a removed comment (okhttp `7fc2993c42`) right above the method (spike 3.6).
- F4. A method whose parse has no body can be located on its first line only (RM #1273, fixed in RM `9480b72a19`); the probe missed that change before the fix.
- F5. No identity contains a line number: a method's identity is its source folder, class, visibility, modifiers, name, parameters, return and thrown types, body hash, comments and annotations (`Method.getIdentifierExcludeVersion`, `element/Method.java:416–465`).
- F6. On a pure NO CHANGE, `backwardStep` returns the same `currentMethod` it was given (`MethodTrackerImpl.java:113–140`): the loop's state after a parsed NO CHANGE equals its state after doing nothing, apart from the report counters `analysedCommits` and `step2`.
- F7. `analysedCommits` and `step2` are written to the experiment CSVs (`AbstractExperimentStarter.java:285–287`).
- F8. Method tracking has four copies of the loop or step: online `track()` (`MethodTrackerImpl.java:32`), online `blame()` (`:306`, its own NO CHANGE check with annotations), local `track()` (`MethodTrackerWithLocalFilesImpl.java:30`, used by `MethodOracleTest`), and forward's `chase` (`MethodForwardWalk`), which parses both sides at every commit and calls `backwardStep` only at changed commits.
- F9. In CodeTracker's order of processed commits, the parent's version of one commit is the next processed commit's version in 73% of the Linux pairs; in the other 27% (merges, side branches) they differ (spike 3.6).

**Inferences**
- I1. Skipping an untouched commit and counting it as a NO CHANGE leaves the history and the report identical (F2, F6, F7), as long as the range used for the check is the method's real range in the commit's version.
- I2. The range can be carried without parsing: lines that no edit touches keep their text and shift by the lines inserted minus deleted above them (F5 means nothing else is needed to match the method at the next parsed commit).

**Assumptions** (and how they are checked)
- A1. The rule's 0 misses on 18,195 steps carry over to other histories. Checked further by the acceptance criteria (histories identical to the baselines recorded on `master`); a miss elsewhere would show as a different history.
- A2. Where the carried version and the commit's version differ (F9), one more diff between them is enough. Checked by the same comparison on Linux, where 27% of the pairs are of this kind.

**Unresolved questions** (for the developer)
- Q1 (decided): the skip is always on; there is no switch, option or property, and users have no control over it.
- Q2 (decided): margin 0 (the most performant of the verified rules).
- Q3. Out of scope but seen: with the #1273 fix, `raw_spin_rq_lock_nested` at `04e49d92` gains `__context_unsafe()` and CodeTracker records NO CHANGE (C attribute macros are not part of the identity). Should such a macro count as a change (like a Java annotation)? Not part of this change.

## 2. Goal

Make online backward method tracking parse only the commits whose diff touches the tracked method, with histories and reports identical to tracking without the skip. Expected: Linux function 03 from 316 s (1,928 parses) to the order of tens of parses; 94.7% fewer parsed commits on the 11 Linux functions, 63% on the Java oracle.

## 3. Scope and non-goals

In scope: method tracking, backward, `track()` online (`MethodTrackerImpl`) and local (`MethodTrackerWithLocalFilesImpl`, so that `MethodOracleTest` exercises the same logic). Always on; no option.

Non-goals (later, each its own change): `blame()` (F8), forward tracking's `chase`, the block, variable, attribute, class, comment, import and annotation trackers, the parse cache and direct file reads (options A and B of the spike), any change to what CodeTracker reports.

## 4. Behaviour

### 4.1 The check

For the tracked method in a version of its file, its **lines** are: the operation's lines, joined with the lines of its comments and javadoc; and its **context lines** are: the package declaration and, for each enclosing class that is not a C/C++ module class, its lines before its first member. A diff (JGit, Myers, `RawTextComparator.DEFAULT`) between an old and a new version **touches** the method when an edit:
- changes or inserts a line of the new version within its lines or context lines, or
- removes lines between two of those lines, or right before the first or right after the last of them.

A method without a body in the parse is always treated as touched.

### 4.2 The loop

For each element taken from the queue, the tracker parses its version as today (it has its range from that parse). Then, for each commit of the file's log, in order:
1. Read the file's content at the commit and at its first parent by path (no parse, no tree walk of the whole commit).
2. If the content at the commit differs from the carried content, diff the carried content with the commit's content; if the diff touches the method, run the full step (step 4); otherwise shift the ranges to the commit's version.
3. If the commit has a parent containing the file and the diff from the first parent to the commit does not touch the method: count the commit as analysed and as a step-2 NO CHANGE, shift the ranges to the parent's version, carry the parent's content, and go on to the next commit, without calling `backwardStep`.
4. Otherwise run `backwardStep` as today, and take the ranges and the content from the parse it made (the left method of a NO CHANGE; for any other result, the queue's next element is parsed when it is polled, as today).

The initial commit, a missing file in the parent, a rename, a merge whose first parent touches the method, and an absent method all go through step 4.

### 4.3 Examples

- A method moved within the file, unchanged: the diff shows it removed and inserted, so step 4 parses the commit and CodeTracker records NO CHANGE, as today.
- The methods it moved past: untouched; skipped, and counted as NO CHANGE.
- Class renamed on a line outside the method: the context lines are touched, so step 4 records the container change as today.
- `@SuppressWarnings` removed from the line above the method: a removal right before its first line, so step 4 records it as today.
- Linux 03, `raw_spin_rq_lock_nested`: parsed at the commits touching it (5 changes, their parents, merges and renames); every other commit is skipped.

## 5. Acceptance criteria

Baselines are recorded on `master` (`cbd6f9e95cb`, RM `9480b72a19`) before any code changes: the graph (nodes, edges, changes) and the report counters of the 202 method oracle histories (local) and of the 11 Linux functions (online), with their times.
1. Every existing test passes.
2. `MethodOracleTest` passes 202/202, and each of the 202 histories has the same graph and report counters as its baseline.
3. The 11 Linux functions give the same graphs and report counters as their baselines; their times are measured against the baseline times.
4. Unit tests of the check cover: an edit inside, outside, and adjacent to the lines; a removal right before and right after; a context-line edit; a method without a body; the range shift through insertions and removals.
5. An integration test on a small repository built in the test (as the synthetic repository of spike 3.6) gives the expected history (written in the test, and equal to `master`'s) for: a reorder, a moved and changed method, a class rename, a removed annotation above the method, and a C function; and it parses only the commits that touch the method.
6. `MethodForwardOracleTest` passes 199/199 (forward is not changed, but calls `backwardStep`).

## 6. Impact on shared code

- `MethodTrackerImpl`, `MethodTrackerWithLocalFilesImpl`: the method element's own trackers; their `track()` loops get the check (not shared classes by the list of AGENTS.md, but tracking logic: tier 4).
- New class for the check and the range shift (`UntouchedMethodCheck`, name to be agreed), in `org.codetracker`.
- No change to `BaseTracker`, `ChangeHistory`, `MethodTrackerChangeHistory`, `HistoryImpl`, the oracle classes or `pom.xml`. (The file content is read with JGit's `TreeWalk.forPath` inside the new class.)

Research impact: none intended. If criteria 2 and 3 hold, the histories and the report counters of the published experiments are unchanged. There is no way back to the old loop other than reverting the change.

## 7. Plan

Branch `skip-untouched-commits` from the latest `master` (`cbd6f9e95cb`), in a worktree (the main checkout has unrelated changes). Each step: test first (RED), then code (GREEN); `mvn -q test -Dtest=<Test>` and read the `Tests run:` counts.

| Step | What | Files | Test (RED first) | Command |
|---|---|---|---|---|
| 1 | The check on two texts and given ranges: touched or not, and the shifted ranges | new `UntouchedMethodCheck` | new `UntouchedMethodCheckTest` (criterion 4, text cases) | `mvn -q test -Dtest=UntouchedMethodCheckTest` |
| 2 | The ranges of a parsed method: its lines with comments and javadoc, the context lines, no body → always touched | `UntouchedMethodCheck` | `UntouchedMethodCheckTest` on Java and C sources parsed with `createModel` | same |
| 0 | Baselines on `master`: graphs, counters and times of the 202 oracle histories and the 11 Linux functions (scratch drivers, not committed) | none | — | scratch drivers (background) |
| 3 | The local `track()` loop (steps 1–4 of 4.2), counting skipped commits as analysed and step 2 | `MethodTrackerWithLocalFilesImpl` | `MethodOracleTest`, plus the 202 graphs and counters compared with the baseline (scratch driver) | `mvn -q test -Dtest=MethodOracleTest` (background) |
| 4 | The online `track()` loop | `MethodTrackerImpl` | integration test on a repository built in the test (criterion 5) | `mvn -q test -Dtest=<that test>` |
| 5 | Linux: the 11 functions, graphs and counters compared with the baseline, times measured (scratch driver, not committed) | none | criterion 3 | scratch driver (background) |
| 6 | Regression: all tests, `MethodOracleTest`, `MethodForwardOracleTest` | none | criteria 1, 6 | `mvn -q test` (background) |
| 7 | Update the spike's progress log and this spec with the results | `docs/` | — | — |

Commit and push only when the developer says so.

## 8. Progress log

### Implementation and verification (2026-12-20)

Branch `skip-untouched-commits` from `master` `cbd6f9e95cb`; RefactoringMiner `3.2.2-SNAPSHOT` at `9480b72a19` (local `pom.xml` bump, not committed).

Files: new `UntouchedMethodCheck` (the check, the lines of a parsed method, the carried state, the file reader); `MethodTrackerImpl` and `MethodTrackerWithLocalFilesImpl` (`track()` loops, and the parent's model kept by `backwardStep`); new tests `UntouchedMethodCheckTest` (25) and `MethodTrackerSkipTest` (2). No shared class, no public API, no `pom.xml` change.

Deviations from the plan (all make the skip apply to fewer commits, none changes a result):
1. Only `.java` and `.c` files are skipped (the languages the probe verified); in other languages a method's identity can depend on lines that the check does not know, such as C++ namespaces.
2. Methods of anonymous classes are never skipped.
3. A file with a lone carriage return is never skipped: the diff splits lines at `\n` only, the parsers also at `\r`.
4. After a step, the loop carries the parent's lines only after NO CHANGE and BODY OR DOCUMENTATION CHANGE (the steps that do not diff the models); it keeps what it carried after ABSENT and IN NON-FIRST PARENT, and drops it after any other step.
5. Step 3 had no failing test first: it keeps the behaviour, so it was verified against the baselines. Step 4's test failed first on `master`'s loop for the intended reason (every commit parsed twice), with its histories already equal to `master`'s.

Checks:
- VERIFIED: `UntouchedMethodCheckTest` 25/25, `MethodTrackerSkipTest` 2/2 (`mvn -q test -Dtest=UntouchedMethodCheckTest,MethodTrackerSkipTest`; counts read from the surefire reports).
- VERIFIED (criterion 2): the 202 method oracle histories (local) have the same graphs (nodes, edges, changes) and report counters as the baseline on `master`. The order of the changes within an edge is compared sorted: an edge keeps its changes in a `HashSet<Change>` (`change/EdgeImpl.java:10`) without `hashCode`, so the order changes from run to run on `master` too. Time of the 202 histories: 400 s on `master`, 326 s.
- VERIFIED (criterion 3): the 11 Linux functions (online) have the same graphs and report counters as the baseline. Times, one run at a time:

| Function | `master` | skip |
|---|---|---|
| 01 `alloc_thread_stack_node` | 249 s | 28 s |
| 02 `kauditd_retry_skb` | 25 s | 4.5 s |
| 03 `raw_spin_rq_lock_nested` | 307 s | 12 s |
| 04 `dma_unmap_phys` | 2.8 s | 2.9 s |
| 05 `resume_target_kernel` | 36 s | 7.2 s |
| 06 `sched_clock_local` | 107 s | 12 s |
| 07 `tracing_saved_tgids_open` | 251 s | 13 s |
| 08 `unwind_deferred_cancel` | 5.8 s | 4.3 s |
| 09 `srcu_readers_active` | 43 s | 6.2 s |
| 10 `devkmsg_write` | 120 s | 16 s |
| 11 `symbol_put_addr` | 203 s | 9.7 s |
| **all** | **about 1,350 s** | **117 s** |

  (01–04 on `master` were rerun alone; 05–11 on `master` ran alone in the first baseline run.)
- VERIFIED (criteria 1, 6): `mvn test` in the worktree: 3,730 tests, 0 failures, 0 errors, 63 skipped (the classes marked `@Disabled` on `master`: `CliBlameTest`, `CodeTrackerBlameTest`, `CodeTrackerBlameWithLocalFilesTest`, `CodeElementLocatorTest`); `MethodOracleTest` 202/202, `MethodForwardOracleTest` 199/199, `BlockOracleTest` 1,280, `VariableOracleTest` 1,416, `AttributeOracleTest` 480.
- NOT VERIFIED: histories other than the 202 oracle histories and the 11 Linux functions (A1); the blame tests (disabled on `master`).
