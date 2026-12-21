# Forward tracking: skip the commits whose diff does not touch the followed methods

Status: **approved 2026-12-20; implemented, see the progress log.** Tier 4 (tracking behaviour of forward method tracking, both trackers; research-impacting if results change). Builds on `docs/skip-untouched-commits.md` (backward, #233). Branch `forward-skip-untouched-commits` from `master` `a44207549b8`.

## 1. Evidence

### Observed facts
- The forward walk parses the file at every commit of its list and at the commit's first parent, in `chase` (`MethodForwardWalk.java`, `model(commitId, filePath, false/true)`), for all lineages of the file at once. On Linux forward function 10 the chase parses were 82% of the time (spike 3.3, before RefactoringMiner #1272).
- A lineage that is present and found by identity in both models, with the same type parameters and annotations, gets NO CHANGE: the chase keeps it with the commit's method object and the same links. Nothing is written to the history and nothing is counted: the report counters come only from the replayed backward steps (`history()` → `count(recorded.report)`).
- The end node of the history is `Method.of(end.method.getUmlOperation(), endVersion)`: it uses the lineage's method object, with its lines.
- Forward probe (spike 3.7; instrumented copy of the walk, every chase commit): with the diff rule checked **both ways**, 0 commits where the rule says untouched but the chase changed something, on the 199 forward oracle histories (13,469 unique chase commits, 60.7% skippable) and on Linux (3,950, 82.4% skippable; function 03 partial, 284 commits, as runs were stopped for low memory). With the rule run in reverse only, 1 miss (junit4 `a6368e40`, `runChild`: the commit removes `classBlock` but keeps its `@Override`, which then annotates `runChild`).
- Merges with a lineage that is not present (its identity changed earlier) must be parsed, as the backward step may follow the non-first parent and bring that identity back. In the probe this never changed anything (229 Java, 680 Linux merges), but it was not ruled out by reasoning.
- Cost of the second direction (`DirBench`, real chase commits): Linux +0.35 ms per commit (0.75 vs 0.41 ms; files of 4,700 lines on average) against 173 ms for parsing the two versions; Java +0.07 ms (0.21 vs 0.14 ms; 746 lines) against 6.5 ms. Reading the two versions from git: 3.3 ms (Linux), 2.2 ms (Java).
- The local cache stores only the first parent (`parentCommitId`); local backward reads the other parents of a merge from `<repo>-<commit>-parent-<N>.json`, and treats a commit without them as having none (`BaseTrackerWithLocalFiles.existsInNonFirstParent`).

### Inferences
- A commit skipped for every present lineage, and that is not a merge with a not-present lineage, is one where the chase would keep every lineage unchanged: skipping it changes nothing but the method objects held by the lineages.
- Because no identity has line numbers, a stale method object is still found by identity at the next parsed commit; only the end node reads its lines, so the end node must come from a parsed model.
- For the local tracker, "a merge" = a `parent-1` cache entry exists: that is the only case where its backward step can follow another parent.

### Assumptions
- A1: the rule found no miss on 17,000 chase commits; it may still miss a case that the data does not contain. Mitigation: unchanged rule exclusions (Java and C only, no anonymous classes, no lone CR, no bodyless methods), both-ways check, merges parsed when a lineage is not present.

### Open questions
- None blocking. Later refinement (not in scope): a cheaper test for merges with not-present lineages (17% of Linux chase commits).

## 2. Goal
Make forward method tracking (online `MethodForwardTrackerImpl` and local `MethodForwardTrackerWithLocalFilesImpl`) skip parsing at chase commits whose diff touches none of the followed methods, with exactly the same histories and report counters. Always on, no switch, margin 0 (as decided for backward).

## 3. Scope and non-goals
In scope: the chase of `MethodForwardWalk` (shared by both forward trackers), the two forward sources, `UntouchedMethodCheck`.
Non-goals: the successor search, the replayed backward steps, `exactLineageInFile` beyond its use of `chase`, backward tracking, blame, other elements, the merge refinement.

## 4. Behaviour
At a chase commit `c` with first parent `p`, for file `f`:
- **Skip** when (a) every present lineage has carried lines and they map, both ways, from their carried version to `p` and from `p` to `c` without being touched, ~~and (b) `c` is not a merge or no lineage is not present~~ (b) the same holds for every watched method, and (c) the diff writes no name of a lineage that is not present. Then every lineage is kept as it is, with its carried lines moved to `c`; nothing is parsed. (Revised by section 9: the merge condition was replaced by (b) and (c).)
- **Watched methods**: after each parse, the other methods of the commit's file named as a lineage that is not present (anonymous classes' methods and initializers included, as `AbstractTracker.getMethod` looks them up); one that the check cannot follow (no body, other language) makes every commit parsed until the next parse.
- Otherwise parse as today; then every present lineage gets its lines from its method in the commit's model (`linesOf`), with the commit's content; a lineage without lines (other language, anonymous class, no body, lone CR) makes every commit of the file parsed until it changes.
- **Both ways**: lines mapped from the older to the newer text must also pass the backward rule from the newer to the older text (catches an annotation that a removal leaves on the method).
- **End node**: taken from the model of the end commit, by the lineage's identity, when the lineage's method object was carried by a skip; otherwise as today.

Example: linux `raw_spin_rq_lock_nested` forward: a commit of `kernel/sched/core.c` that edits only another function is not parsed; `junit4` `a6368e40` (an `@Override` left on `runChild`) is parsed and records the annotation change.

## 5. Acceptance criteria
1. `mvn test` passes (all existing tests).
2. `MethodForwardOracleTest` 199/199, and the 199 forward histories (local) have the same graphs (changes compared sorted) and report counters as the baseline on `master` `a44207549b8`.
3. The 11 Linux functions forward (online): the same graphs as the baseline on `master`; times measured (function 03 if the machine's memory allows).
4. Unit tests for the both-ways rule (including the `a6368e40` text case).
5. An online integration test on a generated repository (Java: reorder, annotation left by a removal, class rename; C function; a merge with a not-present lineage): the history equals backward's and the untouched commits are not parsed.
6. (Section 9) A merge that leaves every followed and watched method alone and writes no name of a not-present lineage is skipped; a commit that turns a watched method into a not-present lineage's method is parsed, and the history then equals backward's (and `master`'s).

## 6. Impact on shared code
None of the shared classes listed in `AGENTS.md`. Changed: `MethodForwardWalk` (its `Source` interface gets one method, a file's content; the merge method of the first version was removed in section 9), `MethodForwardGitSource`, `MethodForwardTrackerWithLocalFilesImpl`, `MethodForwardTrackerImpl`, `UntouchedMethodCheck`.

## 7. Plan
0. **Baselines** on `master`: the 199 forward oracle histories (local; graphs and report counters, time) and the 11 Linux functions forward (online; graphs, times). Scratch drivers, not committed.
1. **Both-ways mapping** in `UntouchedMethodCheck` (new method; the existing backward methods unchanged). RED: `UntouchedMethodCheckTest` new cases (insertion next to the method seen forward; the `a6368e40` text case; shifts). `mvn -q test -Dtest=UntouchedMethodCheckTest`.
2. **Sources**: `content(commitId, filePath)` and `merge(commitId)` in `Source`, online (git) and local (cache: contents from the cached commit, merge = `parent-1` entry). Covered by step 3's tests.
3. **Chase skip** in `MethodForwardWalk`: carried lines per lineage, the skip, the merge condition, the end node from the end commit's model. RED: new `MethodForwardSkipTest` (generated repository, online, counting parsed models; histories equal backward's). `mvn -q test -Dtest=MethodForwardSkipTest`.
4. **Verify local**: the 199 histories against the baseline (scratch comparison); `mvn -q test -Dtest=MethodForwardOracleTest` (background).
5. **Verify online**: the 11 Linux functions against the baseline, times.
6. **Full suite** `mvn test` (background); diff and line-ending review; progress log here; commit only when the developer says so.

## 8. Progress log

### Implementation and verification (2026-12-20)

Branch `forward-skip-untouched-commits` from `master` `a44207549b8`; RefactoringMiner `3.2.2-SNAPSHOT` at `9480b72a19` (local `pom.xml` bump, not committed).

Files: `UntouchedMethodCheck` (`linesInNewer`, `skipForward`, `writesName`); `MethodForwardWalk` (`Source.content`, `Source.merge`, the skip in `chase`, `seenLast`, `track(start, startModel)`); `MethodForwardGitSource`, `MethodForwardTrackerWithLocalFilesImpl` (the two source methods, the start model passed to the walk), `MethodForwardTrackerImpl` (the start model); tests `UntouchedMethodCheckTest` (+13) and new `MethodForwardSkipTest` (4).

Deviations from the plan (none changes a result; the first two make the skip apply to fewer commits):
1. A commit is also parsed when a lineage is not present and the diff inserts or changes a line with that lineage's method name as a word (`writesName`). On `master` such a lineage is dropped at a non-merge commit that adds the identity back (for example a revert in the file); a skipped commit would keep it, and a later merge could then bring it back. Not seen in the probe; added so that the skip cannot differ from parsing there.
2. Checking both ways also treats an insertion right next to the container lines (the package line, a class's lines before its first member) as touching: for example an import inserted right after the package line when the class follows it directly. The probe counted these as parsed too.
3. The entry lineage's lines come from the start model, which the trackers already parse and now pass to the walk (`track(start, startModel)`); a lineage that entered by a move gets its lines at the first parsed commit.
4. The method of a lineage kept through skipped commits is refreshed (one parse of the last skipped commit) only where it becomes an end of the history (`followFile`), not in every chase: the step-3 chases use only the links.
5. Local merge test (`Source.merge`): a `parent-1` cache entry exists, as backward's local step reads (`BaseTrackerWithLocalFiles.existsInNonFirstParent`); the cache folder is built in the forward source, as `REPOS` is private to that shared class.

Checks:
- VERIFIED (criterion 4): `UntouchedMethodCheckTest` 38/38. The 8 both-ways and 5 name tests failed first (`UnsupportedOperationException` stubs).
- VERIFIED (criterion 5): `MethodForwardSkipTest` 4/4, online on generated repositories (Java: reorder, annotation, class rename; an annotation left by a removal, junit4 a6368e40; a merge with a lineage not present; C). On `master`'s chase the 3 skip tests failed where untouched commits were parsed, with the graphs already equal to backward's (nodes with their lines).
- VERIFIED (criterion 2): the 199 forward oracle histories (local) have the same graphs and report counters as the baseline on `master` (changes of an edge compared sorted). Time 584 s on `master` (part of it with unit tests running alongside), 500 s.
- VERIFIED (criterion 3): the 11 Linux functions forward (online, one at a time, `-Xmx11g`) have the same graphs and report counters as the baseline on `master`. Times:

| Function (forward, from its introduction) | `master` | skip |
|---|---|---|
| 01 `alloc_thread_info` | 431 s | 217 s |
| 02 `kauditd_retry_skb` | 40 s | 16 s |
| 03 `raw_spin_rq_lock_nested` | 359 s | 84 s |
| 04 `dma_unmap_phys` | 12 s | 11 s |
| 05 `swsusp_resume` | 67 s | 48 s |
| 06 `__update_rq_clock` | 172 s | 60 s |
| 07 `tracing_saved_tgids_open` | 311 s | 66 s |
| 08 `unwind_deferred_cancel` | 10 s | 8 s |
| 09 `srcu_readers_active` | 58 s | 24 s |
| 10 `kmsg_writev` | 178 s | 76 s |
| 11 `symbol_put_addr` | 298 s | 98 s |
| **all** | **1,936 s** | **709 s** |

Correction (2026-12-20): the total of this column was first written as 609 s, a summing error; the per-function times are unchanged.

- VERIFIED (criterion 1): `mvn test` on `9ae13d4c932`: 3,748 tests, 0 failures, 0 errors, 63 skipped (the classes `@Disabled` on `master`).

## 9. Merges no longer parsed by rule; watched methods (2026-12-20)

### Why
A profile of the online forward walk (functions 03 and 07, one run each) showed that forward parsed 117 and 51 commits, of which 112 and 49 were merges, against 14 and 11 commits parsed by backward: once a lineage was not present, every merge was parsed (behaviour (b) of the first version), on Linux nearly every commit of a file's list.

### The rule, and the defect it fixes
A lineage that is not present comes back only at a commit whose own version has its method (the chase's BROUGHT BY THE COMMIT branch); a merge is no different from another commit there. The first version's other guard, that the diff writes no name of such a lineage, is not enough: a commit can turn another method with the same name into that method by changing only its body. New test `commitThatGivesBackTheMethodOfALineageNotPresentIsParsed`: `m(){a();}` is renamed to `k`, an unrelated `m(){b();}` is added, a side branch changes its body to `a();`, and the branches are merged.
- `master` (everything parsed) and backward from `k`: one history, `m` at c1 renamed to `k`. VERIFIED (a scratch test on `origin/master` `a44207549b8`).
- The first version (`9ae13d4c932`) skipped the side commit (no name written), then parsed the merge, where backward's step follows the side parent, and gave an extra end node `m` at the merge. VERIFIED (graph assertion run on `9ae13d4c932`).
- Without watched methods (only the merge condition removed), the side commit is skipped. VERIFIED (the test failed at `assertParsed(side)`).

So the rule is now: after each parse, the chase also carries the lines of the **watched methods**, the methods of the file whose name is that of a lineage that is not present and whose identity is not a present lineage's (compared by identity: RefactoringMiner's `UMLOperation.equals` leaves out the body). A commit is skipped only if it leaves the present lineages' and the watched methods' lines alone (both ways) and writes no such name. A method with that identity can then only appear by changing a watched method's lines or by writing the name. `Source.merge` is removed from both sources.

The backward skip (#233) follows one method that is always present, and has no lineage that is not present: this defect cannot arise there.

### Verification (final code)
- VERIFIED: `MethodForwardSkipTest` 5/5. `mergeThatLeavesTheMethodsAloneIsSkipped` (the former merge test, now expecting the skip) failed on `9ae13d4c932`; the new test failed on `9ae13d4c932` and without watched methods. `UntouchedMethodCheckTest` 38/38, `MethodForwardRenamedFileTest` 1/1.
- VERIFIED: the 199 forward oracle histories (local): graphs and report counters identical to the baseline on `master`; 480 s.
- VERIFIED: the 11 Linux functions forward (online, one per JVM, `-Xmx11g`): graphs and report counters identical to the baseline on `master`.

| Function | `master` | first version | final | backward (with #233) |
|---|---|---|---|---|
| 01 | 431 s | 217 s | 161 s | 28 s |
| 02 | 40 s | 16 s | 14 s | 4.5 s |
| 03 | 359 s | 84 s | 25 s | 12.5 s |
| 04 | 12 s | 11 s | 5 s | 2.9 s |
| 05 | 67 s | 48 s | 43 s | 7.2 s |
| 06 | 172 s | 60 s | 58 s | 12.0 s |
| 07 | 311 s | 66 s | 36 s | 12.5 s |
| 08 | 10 s | 8 s | 7.5 s | 4.3 s |
| 09 | 58 s | 24 s | 20 s | 6.2 s |
| 10 | 178 s | 76 s | 59 s | 15.6 s |
| 11 | 298 s | 98 s | 84 s | 9.7 s |
| **all** | **1,936 s** | **709 s** | **514 s** | **116 s** |

One run each; run-to-run variation not measured (an earlier run of the same rule, before the identity comparison, took 488 s).

### What is left (not in this change)
With merges no longer parsed by rule, parsing is a small part of forward's time on Linux. A profile of the option 1 prototype (before the identity comparison; one run): the file's commit list (`log`, which computes the ancestry path between the start and the end commit over every commit of the repository) takes 8 s in 03, 18 s in 07 and 28 s in 11; the commit models of the successor search take 83 s in 01 (13 commits) and 27 s in 11 (3 commits); backward steps take 31 s in 01. These are options 2 and 3 of the investigation, not changed here.
- VERIFIED: `mvn test` on the final code: 3,749 tests, 0 failures, 0 errors, 63 skipped (the classes `@Disabled` on `master`); `MethodForwardOracleTest` 199/199.
