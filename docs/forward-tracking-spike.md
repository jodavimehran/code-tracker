# Spike: forward tracking (past → present)

Status: **walk of section 5 approved 2026-12-18; method oracle line ranges done (section 8, `c60fe90fe38`); implementation spec and plan approved 2026-12-19 (section 9); implemented, AC1 to AC4 verified, not committed (section 8).** Rewritten 2026-12-19 on branch `forward-tracking` (from `master` `209c866fa15`, after PR #230).

**Foundation: online and local backward method tracking are fully aligned (PR #230, section 2).** They step the same commit lists, with the same per-commit step and the same merge rule, and give identical histories in all 202 method oracle cases. The method oracle follows the same rule. Forward tracking is built on this one backward approach: every forward result is checked against it, online or local, with no exception list.

Every statement is labelled: **Observed** (seen in code, data or a run, with its source), **Measured** (a count from a run, with the script), **Inference** (reasoning from facts, not seen directly), **Assumption** (not checked), **Question** (for the developer).

---

## 1. History of this spike

- **v1 (2026-12-15 to 2026-12-18, abandoned):**
  - **v1's rule:** forward tracking would mirror backward tracking. For the commit walk, v1 chose the ancestry path (`git rev-list --ancestry-path S..E -- <file>`, decision D1). For merges, v1 inferred from backward's per-commit step (`existsInNonFirstParent`) that backward follows **one** branch through a merge, then built "plan revision 4" on that inference: per-branch states and a history that keeps only the chain of branches the end commit came through.
  - **The inference was wrong.** v1 never read the loop that calls the step (section 2.1). Backward steps **every** commit of its `git log` list, on every branch the list contains. At junit4 merge `b5fb9c92` the method is unchanged against the first parent, and backward still reports changes from the second branch, because they are in its list.
  - **The walk differed from backward's too.** The ancestry-path list keeps commits that git's history simplification removes from backward's list (section 3), so v1 stepped thousands of commits backward never steps.
  - **The cost:** about 3.4 GB of cached commits were added to the `oracle` repository for v1's walk (section 4.4).
  - **Developer's decision (2026-12-18):**
    - branch `forward-tracking` (v1) deleted;
    - `EmpiricalSEConcordia/oracle` `master` reset from `17df47f81d6` to `e8308684894`;
    - `jodavimehran/code-tracker` `master` reset from `d142284eb9a` to `e217f15c82d`;
    - both done by force-push with lease.
  - **Backup:** v1's commits are in a git bundle, with its uncommitted work, forward lists and spike text: `C:\Users\umroot\AppData\Local\Temp\claude\s\329348515447\scratchpad\old-forward-branch\`. This is a temporary folder: move it if it should be kept. The old oracle tip is on a local-only branch, `local-forward-cache-backup`, in the `oracle` submodule.
- **v2 (2026-12-18 to 2026-12-19, branch `forward-tracking-git-log`, never pushed):** measured the walks (section 3), proposed the walk of section 5, ran checks A1 to A3, and replayed v1's line-range commit (`0f709fed7dc`, from `b11511e3188`). It also found that online and local backward disagree at merges, which led to PR #230.
  - **Deleted on 2026-12-19 by the developer's decision.** After #230 changed 16 method oracle histories, the line-range commit no longer applied: 3 files conflicted, and in 13 more the old ranges would sit on entries that now name other commits.
- **This branch** starts from `master` `209c866fa15`, with backward aligned.

---

## 2. How backward method tracking works (Observed, `master` `209c866fa15`)

### 2.1 The loop (`MethodTrackerImpl.track()`)

1. A queue holds the methods to look for. It starts with the method at the start commit.
2. For the current method and its file, the commit list is `getCommits(repository, <current method's version>, <file>)`. That is a JGit walk with a path filter (`BaseTracker.getCommits`). The code comment says it is the walk of `git log <version> -- <file>`, so git's default history simplification applies (section 2.2).
3. **Every** commit of the list is stepped, in list order. For each commit C:
   - find in C the method with the current method's **exact** identity (`equalIdentifierIgnoringVersion`, which includes the body hash); if there is none, **skip C**;
   - otherwise run the per-commit step against C's **first parent**: no change, then the **merge rule** (`existsInNonFirstParent`), then body/documentation change, then refactorings in the file, then commit-level refactorings, then "added".
   - The step returns the method to look for next; the loop continues with the next listed commit.
4. When the method is found in **another file** in the parent (a move), it is queued; the next round sees a different file and runs a **new** `getCommits` from that method's version, on the old file.
5. `blame()` has the same loop.

**Inference:** backward is an identity chase over the simplified list, ordered by git's walk, not a branch-by-branch walk. A side-branch change appears in the history if its commit is in the list and the method's identity at that commit matches the one being chased.

### 2.2 The merge rule

- **Observed:** if C is a merge and the method in C is identical (ignoring version and annotations) to the method in a **non-first** parent, the step records nothing at C and moves on (`MethodTrackerImpl`, "NO CHANGE IN A NON-FIRST PARENT OF A MERGE COMMIT"). The change is then found at the side-branch commit that made it, which is also in the list.
- **Example (VERIFIED with git):** okhttp `RealCall.execute`. Merge `ff622aff` (2014-11-29) keeps `execute()` exactly as in its second parent; side commit `b72c9567` changed it from exactly the first parent's version to exactly the merge's. Backward credits `b72c9567`; the oracle has `b72c9567` as `commitId` and the merge as `altCommitId`.
- **Consequence (Observed, jetty `HttpTransportOverHTTP2.send`):** at merge `448100ff` (2016-09) the method equals the 9.3.x side branch's version. Four earlier main-branch changes (`279e56d3`, `d8961139`, `65b11654`, `98c328fb`) are not in the lineage of the merged text, so backward does not report them; the merge itself shows no change.

### 2.3 Online and local are aligned (PR #230, merged 2026-12-19)

- **Observed:** `MethodTrackerWithLocalFilesImpl.track()` (used by `MethodOracleTest`) has the same loop and, since #230, the same merge rule at the same step. Lists come from `src/test/resources/method/<case>.json` (`commitLogMap`, keyed by the version the list starts from); commits come from `oracle/commits`.
- **Observed:** the local merge rule (`BaseTrackerWithLocalFiles.existsInNonFirstParent`) reads RefactoringMiner's per-parent cache entries, `oracle/commits/<repo>-<merge>-parent-N.json` (`ChangedFileInfo` diffed against parent N). They list only the files the trackers read. A commit without such entries is treated as having no non-first parent.
- **Measured (2026-12-19, RM 3.2.1):**
  - online and local backward give **identical** histories in all 202 method cases (0 differing change keys; 69 before #230);
  - `MethodOracleTest` 202/202 against the aligned oracle;
  - `BlockOracleTest` 1280, `VariableOracleTest` 1416 and `AttributeOracleTest` 480 pass unchanged (their local trackers have no merge rule yet; not in #230's scope).
- **Observed (oracle):** 16 method histories changed in #230. 30 changes moved from merges to side-branch commits, each keeping the merge as `altCommitId`. 5 side-branch changes were added. The 4 jetty `send` changes of section 2.2 were removed. `README.md` documents `altCommitId` and the rule.
- **Observed (cache):** oracle commit `19991c90a22` added 35 per-parent entries (one for every merge at which online backward runs the merge rule over the 202 cases), plus the hibernate-search entries `8c951cada1` and `37512a9d3e`. Code-tracker `master` points to it (`0bf0242af8e`).
- **Why this matters for forward (Inference):** there is now one backward behaviour. A forward history can be compared with local backward on the oracle cases offline, and the result carries over to online tracking. Any forward rule that differs from backward's is a forward defect, not a choice between two backward variants.

### 2.4 Git's history simplification

- **Observed (git documentation, default mode):** a merge whose file equals one parent's file (TREESAME) is not listed, and only that parent is followed.
- **Observed (v1 step 8):** for the oracle cases, 20,334 such merges were not in backward's lists and therefore were never cached.
- **Consequence for moved files (Measured, section 3):** after a file is moved away, a later merge whose parents both lack the file is TREESAME for that path, so git drops a side branch that still had the file. The list therefore depends on **where** the walk starts.

---

## 3. Commit walks compared (Measured 2026-12-18, before #230)

#230 changed no commit list; it moved oracle changes between commits. The list comparisons below therefore still hold. The counts of "oracle changes on those commits" were taken on the oracle before #230.

**Setup.**
- Scripts `walks.py`, `why.py` and `bwanc.py`, in the session scratchpad folder `walks/`, run on the local clones.
- 199 method cases have one `introduced` entry; 14 of them have no list file under their own name and were left out. That leaves 185 cases.
- Each case is split into **segments**, one per file the method lived in: 649 segments, 185 in the method's last file and 464 in a file the method later left.
- For a segment in file F:
  - `S` is the commit where the method entered F: the `introduced` commit or the move into F;
  - `K` is the version backward started F's list from: the oracle start commit for the last file, or the parent of the move out of F;
  - `E` is the oracle start commit, which is the forward end.
- Each list is limited to the segment: S, or commits that descend from S, and are K or ancestors of K.

| Name | Command | Meaning |
|---|---|---|
| BW | backward's recorded list = `git log K -- F` | what backward steps |
| LOG | `git log E -- F` | one simplified walk from the end, per file |
| ANC | `git rev-list --ancestry-path S..E -- F` | v1's walk |

| Comparison | Segments | Commits | Oracle changes on those commits |
|---|---|---|---|
| LOG ⊆ ANC | all 649 | — | — |
| LOG ⊆ BW | all 649 | — | — |
| LOG = BW in the method's **last** file | all 185 | — | — |
| BW not in LOG | 55 (all in an earlier file; 17 cases) | 752 (750 non-merges, 2 merges) | 310 |
| BW not in ANC | 55 | 55: only S itself (`S..E` excludes S) | 46 (the move into F) |
| ANC not in BW | 303 | 14,631: 14,468 TREESAME merges, 2 other merges, 161 non-merges | 0 |

**What this shows.**
- In the last file, `git log E -- F` gives exactly backward's list.
- In an earlier file, `git log E -- F` loses whole branches that backward steps (17 cases, for example javaparser `JavaParserFacade`, spring-boot module moves, spring-framework `ServletHttpHandlerAdapter.service`, junit5 `DefaultLauncher`).
- Backward's list is always contained in the ancestry path plus S. The ancestry path adds 14,631 commits, none with an oracle change.
- **Inference:** backward's list for F is "the ancestry path, simplified as seen from K", and K is the version just before the method leaves F. Forward learns K only when it reaches the move, so for an earlier file it must recompute the list then (section 5, step 3).
- **Renamed or moved files:** backward never uses `--follow`. It detects moves itself, then runs a new `git log` from the version before the move, on the old path.

---

## 4. What earlier work found that still holds

### 4.1 Oracle facts

- 199 of 202 method histories have one `introduced` entry; 2 have two, 1 has none. Blocks: 1276 of 1280; variables: 1414 of 1416.
- The method oracle on `master` has no line numbers other than `functionStartLine` at the backward start. For 24 of 199 methods, no block or variable entry gives a line inside the method at its introduction. **Question Q1.**
- `OracleTest` keys changes by `changeType + commitId`; entries that share a key count once.
- `altCommitId` is read by no code; it documents the other commit that could be credited (section 2.2).
- In 31 method entries, names differ from CodeTracker's only in the source folder (RefactoringMiner #1270, fixed in RM `3.2.2-SNAPSHOT`); 34 name lines in 5 histories were repaired by v1's step 0a.
- A Javadoc-only edit is not a `documentation change` in either direction: the documentation hash covers the comments inside the method (`Method.getDocumentsSha512`).

### 4.2 Work of v1 recoverable from the bundle

- **Step 0a (`b11511e3188`):** line ranges on every method oracle entry (`elementStartLineBefore/After`, `elementEndLineBefore/After`) and the 34 name repairs. It cannot be replayed as it is: 16 histories changed in #230 (section 1). **Question Q1.**
- **Forward test derivation (D8, D11):** forward cases derived from the oracle JSON when the tests run. Start: the `introduced` entry. End: the backward start. Expected: the other entries.
- **Option C:** forward proposes successor candidates; the extracted backward step, run from each candidate against the same parent on a fresh history, verifies them; `ChangeHistory.copyFrom` copies the verified edges; `Change.Type.INLINED`; `MethodTracker.Builder.endCommitId` and `buildForward()`. **Question Q4.**

### 4.3 Forward defects found and fixed in v1 (walk-independent; each had a failing test first)

- **Files moved unchanged to another source folder** (`MoveSourceFolderRefactoring`, outside the commit diff): the forward step must propose the method in the moved file (spring-boot `40bf334871`, `0ba4830b4f`).
- **The same move with a line-ending change:** match the moved method **by lines, not character offsets** (javaparser `0bf897c1`).
- **A method moved to a new file while its old file gets a lookalike** (junit4 `078e45b`): propose methods with the same signature in the files the commit **adds** first, then verify.
- **Performance:** at a merge, every check that needs only the tracked file must come before the commit-level diff (elasticsearch `25fd9e26`, 2,763 changed Java files, took 34 minutes before).

### 4.4 The oracle cache

- **Observed:** v1's two cache commits (about 3.4 GB) were removed from the oracle `master`; local backward never needed them.
- **Observed:** the cache now also holds the per-parent entries of #230 (section 2.3).
- **Measured (A3, section 5.1):** forward's walk reads only cached data, apart from list data (section 5).

---

## 5. Forward walk (approved 2026-12-18)

**Goal:** step exactly the commits backward steps, file by file, with backward's per-commit step and merge rule.

**Rule.** For each file F the method lives in, from the commit S where it entered F:
1. **List:** `git log E -- F`, keeping only S and the commits that descend from S. Step them oldest first.
2. **The method is still in F at E:** done. This list is exactly backward's list (measured: 185 of 185 final-file segments).
3. **The method leaves F at commit M:** recompute F's list as `git log K -- F` (K = M's parent that holds the method), limited to S..K. This is backward's own list for F. Step the commits not stepped yet, then continue in the new file from M.
4. **The list ends, the method is still in F, but F at E doesn't hold it:** the move happened on a branch that `git log E -- F` skipped. On `git rev-list --ancestry-path S..E -- F`, find R, the oldest commit that deletes F against its first parent (when there are several, R is an ancestor of the others). If the method leaves F at R, then M = R. Otherwise step `git log R^1 -- F`, limited to S's descendants, to find M. Then go on as in 3.
5. **At a merge, the merge rule of backward applies** (section 2.2): if the method at the merge is identical to its version in a non-first parent, the merge records no change. Locally, the per-parent entries give the non-first parents (section 2.3).
6. **A merge takes the method from another source folder of a non-first parent P** (added 2026-12-27; backward's step is `IN_OTHER_FOLDER_OF_NON_FIRST_PARENT`): `git log E -- F` does not have P's commits, because neither the merge nor its first parent has F. If no lineage reaches E, or the walk met such a step, look for the merges on the ancestry path from S to E that do not have F, while P has it, and that change F's counterpart in another source folder. Step `git log P -- F`, limited to S's descendants, and go on in the new file from the merge, if backward's step at the merge leads to P's method.

**Measured basis:**
- In 409 of 464 earlier-file segments, M is in `git log E -- F`, and that list already equals backward's.
- In the other 55 segments (17 cases), M is missing from `git log E -- F`; these are exactly the 55 segments that lose commits. In all 55, step 4 finds M, and step 3 then gives backward's list.

**Rejected:**
- *The ancestry path alone* (v1): it steps 14,631 commits backward never steps.
- *Forward finds only the end, then a backward run builds the history:* the same work to find the end, plus a full backward run.

**Open point for the design (Inference, NOT VERIFIED): lineages the merge drops.** In jetty `HttpTransportOverHTTP2.send`, a forward chase from the past meets the four main-branch changes of section 2.2 before it meets merge `448100ff`, and each of them matches the method it is chasing. Backward never reports them, because at the merge it continues with the side branch's version. So forward must not report a change whose lineage a later merge drops in favour of another parent. How forward learns this (for example, by keeping candidate chains until a merge decides between them) is part of the implementation plan. **Question Q5.**

### 5.1 Results of the checks (2026-12-18)

- **A1 (stepping oldest first gives the same changes): VERIFIED at git level only.** In all 202 method oracles (before #230), every pair of change commits is related by ancestry (`a1.py`). NOT VERIFIED on histories: that needs the forward code; the oracle tests will cover it. After #230 the oracle still holds no parallel changes: it follows backward's lineage (Inference).
- **A2 (step 4 finds the right M): FAILED as first written; step 4 corrected.** On the 55 segments:
  - in 54, M deletes F against its first parent; in 48 of them it is the only commit on the ancestry path that does;
  - in 7 (javaparser, M = `9c53c2cbc`, a package rename), merge `eb62ea2fa` also deletes F against its first parent; M is the older one, an ancestor of the merge;
  - in 1 (javaparser `SourceFileInfoExtractor.solve`, F = `src/main/java/me/tomassetti/symbolsolver/ProjectResolver.java`), the method moves out at `37f93be64` but F stays until `f4b07b1a2`; `git log f4b07b1a2^1 -- F` contains `37f93be64`;
  - all 55 M are cached as regular entries.
- **A3 (the local tests have the data): VERIFIED for the cache; new list data needed.** For every commit of backward's lists inside the segments, the cached entry holds F in `filesBefore` and the parent's file is on disk (11,932 of 11,938 commits; the other 6 are flink `DataStream.filter` entry commits that the script misassigned, and the cache holds their files). No new cache entries are needed. The local tests lack list data: `git log E -- F` for earlier files, the "descends from S" test, and R for step 4.

---

## 6. Questions for the developer

- **Q1 (start line):** ~~record the ranges again?~~ Decided 2026-12-19: every change in the method ground truth gets its line range; forward reads its start line from the `introduced` entry (`elementStartLineAfter`). Done in step 1 (section 8).
- **Q2:** ~~the cases where backward and the oracle disagree~~ Resolved by PR #230: online, local and the oracle agree on all 202 method histories.
- **Q3:** ~~approve the walk of section 5?~~ Approved 2026-12-18; step 4 corrected after A2; step 5 (merge rule) added 2026-12-19 after #230.
- **Q4:** ~~restore v1's pieces or rewrite them?~~ Decided 2026-12-19: **rewrite the whole implementation** (section 9). v1's bundle is reference only.
- **Q5:** ~~forward and lineages a merge drops?~~ Decided 2026-12-19: forward matches backward (jetty `send` gets no change at the four main-branch commits).

## 7. Reproducing the measurements

- Clones: `C:/Users/umroot/eclipse-workspace/clonedProjects/<owner>/<repo>`.
- Oracle: `src/main/resources/oracle/method/{training,test}/*.json`; backward lists in `src/test/resources/method/*.json`; cache in the `oracle` submodule, `commits/`.
- Walks: `python -I walks.py`, then `why.py` and `bwanc.py` (scratchpad folder `walks/`).
- Backward alignment: the temporary tools `OnlineVsOracleTmpTest` (online vs oracle keys), `MergeCheckRecorderTmpTest` (every call of the merge rule) and `ParentEntryWriterTmpTest` (writes per-parent and regular entries), kept outside the repository in the scratchpad folder `merge11/tmp-tests/`.

## 8. Progress log

### Step 1: line ranges for every method oracle change (2026-12-19)

- **What:** the four optional fields `elementStartLineBefore`, `elementEndLineBefore`, `elementStartLineAfter`, `elementEndLineAfter` (RefactoringMiner `LocationInfo` range, Javadoc and annotations included) on every change entry of the 202 method oracle files; `Before` is left out for `introduced` entries. The oracle `ChangeHistory` class reads them (shared class; approved for v1's step 0a and re-applied from `b11511e3188`), and `README.md` documents them.
- **How:** the temporary `MethodRangeDumpTmpTest` (not committed) ran the aligned local backward tracker of `MethodOracleTest` on all 202 histories and dumped every edge with its methods' ranges (RM `3.2.2-SNAPSHOT`, set locally in `pom.xml`, never committed). `insert_ranges.py` (scratchpad `merge11/`) matched each entry to an edge by change type, child commit and both names; else by the names without their source folder; else by the single edge of that type and commit. It inserted the lines as text, after `elementFileBefore` and `elementFileAfter`, with each file's indentation and line ending.
- **Results:**
  - 4,772 entries: 4,753 matched by names, 18 by names without the source folder, 1 by the single edge (junit4 `evaluate`, the anonymous class name); 0 unmatched (VERIFIED);
  - 34 names repaired in 5 histories, the same 34 as v1's step 0a (VERIFIED);
  - every entry has the `After` range and every non-`introduced` entry the `Before` range (VERIFIED);
  - cross-check with v1's independently recorded `b11511e3188`: all 4,737 entries that PR #230 did not change have exactly v1's ranges (VERIFIED); the 35 entries #230 changed were recorded new, and in each the range holds the method in the file at that commit, checked with git (VERIFIED);
  - diff: 202 oracle files, 18,682 inserted range lines and 34 changed name lines; `git diff --stat` equals `git diff --ignore-cr-at-eol --stat`; line endings unchanged (200 LF, 2 CRLF) (VERIFIED).
  - `mvn -q test -Dtest=MethodOracleTest` (RM `3.2.2-SNAPSHOT`): 202 tests, 0 failures (VERIFIED). The block, variable and attribute oracle tests were not run: their oracle files did not change, and the new `ChangeHistory` fields are optional.

### Implementation step 1: forward oracle test and API stubs (2026-12-19)

- `MethodForwardOracleTest` (new): the 199 method histories with exactly one `introduced` entry, tracked forward from that entry (`commitId`, `elementFileAfter`, method name, `elementStartLineAfter`) to the oracle start commit; expected counts are backward's (`method/*-expected.txt`). The 3 histories left out are the 2 with two `introduced` entries and the 1 with none (section 4.1).
- `MethodTracker.Builder`: `endCommitId`, `buildForward()`, `buildForwardWithLocalFiles()`.
- RED: `mvn -q test -Dtest=MethodForwardOracleTest`: 199 tests, 199 errors (`UnsupportedOperationException` of the stubs) (VERIFIED).

### Implementation step 2: backward's per-commit step extracted (2026-12-19)

- The body of the commit loop of `MethodTrackerImpl.track()` and of `MethodTrackerWithLocalFilesImpl.track()` moved, unchanged, into `backwardStep(changeHistory, currentMethod, currentMethodFilePath, commitId, historyReport)`. Each `continue` and `break` of the loop became a return of a `MethodBackwardStep` (new): its kind, the method to look for next, and the methods linked in the parent. A script did the move and checked that every replaced line was the expected `continue;` or `break;`. `blame()` is unchanged.
- `mvn -q test -Dtest=MethodOracleTest`: 202 tests, 0 failures (VERIFIED).
- Online backward vs oracle (temporary `OnlineVsOracleTmpTest`, clones): 0 differing change keys in 202 cases, as before (VERIFIED).

### Implementation steps 3 to 7: the forward walk (2026-12-19, in progress)

- **Design (Inference, from section 2.1):** backward's list loop is a map over the list: at each commit, the method looked for is mapped to the method looked for next. Forward steps the same list oldest first and inverts the map: a method of commit C is a successor of a method M of C's parent when backward's step from it leads to M (verified with `backwardStep` on a scratch history). Forward keeps every lineage the inverse allows, including "unchanged" ones, and a lineage ends in the result only if its method is in the last listed commit of its file (the file there equals the file at the end commit). A lineage that a later merge drops (Q5) never reaches the end, because backward's map follows the merge's other parent. The history is then built by running the chosen lineage's backward steps newest first, as backward does, so the change types are backward's.
- **Lists (section 5):** `git log E -- F` limited to the start and its descendants; when a lineage leaves F at M, F is chased again on `git log M^1 -- F` (step 3); when no lineage reaches the end or leaves F, the list before the first deletion of F (step 4).
- **Successors proposed, in order, stopping at the first that verifies:** the same method with another body, documentation, annotations or type parameters; the diff of the file; files moved unchanged to another source folder (matched by lines, 4.3); the diff of the commit.
- **Local data:** `MethodForwardRecorderTmpTest` (temporary) runs online forward on the clones and records the answers of the list queries in `src/test/resources/method-forward/<repository>.json`; the local tracker reads them and fails on a query that was not recorded, or on a commit missing from the cache (it never fetches).
- **Deviation from the plan (to report):** steps 3 to 8 were built together, as the inverted map covers them at once; the per-step test counts are therefore reported from one run.
- **Successor tiers, final order:** the same method with another body, documentation, annotations or type parameters; the same signature in a file the commit adds; the diff of the file; files moved unchanged to another source folder; the diff of the commit.
- **Runs (online, clones, RM `3.2.2-SNAPSHOT`, `MethodForwardRecorderTmpTest`):** first full run 171 of 199 histories exactly the oracle's; after the fixes below, the 28 others were rerun (VERIFIED per fix on the cases named).
- **Problems found and fixed (each seen failing on the named cases first, then passing):**
  1. A method introduced by a refactoring (Extract Method) has a `REFACTORED` step at its introduction, linked only to an added node; the start check accepts it (checkstyle `CommonUtils.createPattern`).
  2. `git log E -- F` can be empty when F was deleted later (git drops F's history at the deletion); the start was then taken as present at the end. An empty list now says the method is not known to be there, so step 4 applies (18 cases: javaparser, spring-boot, spring-framework, junit5).
  3. The diff of the commit pruned the unchanged tracked method: `getUMLModelPair` was given the old file path, so the rename hint matched the moved class. Forward now passes the file the old file became (git's rename hint), as backward passes the method's own file (flink `DataStream.filter`, hibernate-orm `AnnotationBinder.bindClass`, 5 junit4 cases in part).
  4. junit4 `078e45b` (as in 4.3): the method moves to a new file while a method of the old file also verifies; the tier "same signature in a file the commit adds" now comes before the diff of the file (5 junit4 cases).
  5. A method's identity leaves out its type parameters, so a type parameter change keeps the identity; backward records it in its no-change branch. Forward now runs the step there when type parameters or annotations differ (junit5 `NodeTestTask.execute`).
- **Several descendants in the end commit (Decided 2026-12-19: a tree):** pmd `AbstractScope.getVariableDeclarations` is pushed down into three subclasses, hadoop `SchedulerNode.unreserveResource` continues in two classes; backward from each descendant leads to the start. Forward returns all of them in one history, a tree (shared steps run once); `MethodForwardOracleTest` compares the branch that ends at the oracle's method (that node and its ancestors) with backward. Both cases then match the oracle (VERIFIED, online).
- **Full online run (2 cases at a time; the first attempts were stopped by the system for low memory, as the test JVM takes `-Xmx12g`):** 198 of 199 exactly the oracle's. The one left, junit5 `NodeTestTask.execute`, lost its type parameter change in the test's branch selection: around a type parameter change, versions with the same identity are not always linked as predecessors. The test now selects a branch only when the history has more than one node in the end commit; then online forward gives 199 of 199 (VERIFIED: full run plus the 3 cases rerun after the test fix).
- **Local run (`mvn -q test -Dtest=MethodForwardOracleTest`, recorded answers):** 173 of 199 pass; 26 errors, all "commit not in the oracle cache" (local forward never fetches). Check A3 measured backward's exact lists only; `git log E -- F` of an earlier file also lists commits that change F after the method left it. Fix 6: the chase of a file stops once a lineage has left it and no lineage is in it any more; backward's list of the file (step 3) ends before those commits. Then 192 of 199 pass, 0 failures, 7 errors (VERIFIED).
- **The 7 remaining errors (Observed):** forward read 76 commits backward never reads: the other branches of the two trees (hadoop 8, pmd `LocalScope` 56), and side-branch commits of an earlier file before the move, which `git log E -- F` lists but backward's list from the move does not (junit5 `DefaultLauncher` 3 cases sharing 2, okhttp `RealCall.execute` 4, pmd `JUnitTestsShouldIncludeAssertRule` 6). **Decided 2026-12-19: add them to the cache.** The temporary `ForwardEntryWriterTmpTest` (#230's `writeRegular`) wrote 76 full regular entries from the clones with RM's `populateWithLocalRepositoryAndSaveFiles` (769 new files, 12.4 MB; no existing file changed), in the oracle submodule, not committed yet.

### Completion of steps 3 to 9 (2026-12-19)

- **AC1 (VERIFIED):** `mvn -q test -Dtest=MethodForwardOracleTest`: 199 tests, 0 failures, 0 errors (796 s).
- **AC2 (VERIFIED):** online forward (clones, `MethodForwardRecorderTmpTest`, 2 cases at a time) gives exactly the oracle's changes in 199 of 199, every commit it reads is cached, and it recorded byte-identical answers; local gives exactly the oracle's changes too, so online and local agree on all 199.
- **AC3 (VERIFIED):** `mvn -q test -Dtest=MethodOracleTest`: 202 tests, 0 failures (after all forward changes; backward code unchanged since step 2, where online backward vs oracle also gave 0 differences).
- **AC4 (VERIFIED):** no change under `src/main/resources/oracle`, `src/test/resources/method` or `experiments/`; `pom.xml` (RM `3.2.2-SNAPSHOT`) stays local.
- Shared classes changed: `MethodTrackerImpl`, `MethodTrackerWithLocalFilesImpl` (step extraction) and `MethodTracker` (additions), as approved; `BaseTracker` and `BaseTrackerWithLocalFiles` were not needed.

### Performance: the successor search (2026-12-19)

- **Observed (JFR, one history alone):** elasticsearch `IndicesSegmentResponse.addCustomXContentFields` took 251 s forward vs 4 s backward. At three source folder moves (2,427 to 4,307 changed files, all "added"), the tier "same signature in a file the commit adds" verified hundreds of `toXContent(XContentBuilder, Params)` lookalikes, each with a backward step that reloads the whole commit (`getCommitModel`, 71% of samples). elasticsearch `BulkRequest.add` (175 s) spent 95% in the diff of the commit at two merges (3d0cedba, 602a0f18) where backward follows the other parent, each diffed twice.
- **Changes in `MethodForwardWalk`:**
  1. the added-files tier skips files moved unchanged to another source folder (`fileContentsCurrentTrimmed`): they cannot hold a method the commit moved;
  2. `successors` is cached per commit and method within a walk (a file chased again, by step 3 or step 4, no longer repeats it);
  3. before the diff of the commit, forward stops when backward's step from a method of the same file (tiers 1 and 3) is `IN_NON_FIRST_PARENT`: backward follows the merge's other parent, so the first parent's lineage ends there. **Assumption:** no other method of the merge leads back to the first parent's method; supported only by the oracle run below.
- **Results (`mvn -q test -Dtest=MethodForwardOracleTest`, local):** 199 of 199 pass for each configuration; wall time 796 s → 584 s (1) → 506 s (1+2) → 445 s (1+3) → 417 s (all) (VERIFIED). Alone: `addCustomXContentFields` 251 s → 6–13 s, `BulkRequest.add` 175 s → 8 s, each history identical to master's apart from the order of changes within an edge, which varies between runs (VERIFIED). Per-history times inside the suite vary a lot, as histories run in parallel.
- **NOT VERIFIED:** online forward (clones) after these changes; `MethodOracleTest` was not rerun (backward code unchanged).

### Performance: commit models read once per walk (2026-12-19)

- **Observed (JFR, the 199 histories one after another, after the change above):** forward 794 s vs backward 340 s; half of forward's samples are in backward's step (31% verifying successors on scratch histories, 19% rebuilding the history in `history()`), and `getCommitModel` loads the whole commit again on every call (7–10%).
- **Change:** `MethodForwardTrackerWithLocalFilesImpl` builds backward's local tracker as a subclass that keeps each commit model and light commit model for the walk. Backward's step adds the moved class to a commit's source folder moves (`MethodTrackerWithLocalFilesImpl`, "All refactorings"); each read trims those lists back to their loaded size, so every step sees what a fresh load gives. No shared class changed.
- **Results (scratch driver, the 199 histories alone, one JVM):** forward 811 s → 684 s (−16%); 199 of 199 histories identical to those before the change, edge by edge, with the order of changes within an edge sorted (VERIFIED).
- **NOT VERIFIED:** `mvn -q test -Dtest=MethodForwardOracleTest` with the cache: the run was stopped by the system for low memory (15.7 GB machine, test JVM `-Xmx12g`, histories run in parallel) about 3 minutes in. **Assumption:** the cache raises peak memory, as each parallel walk keeps its commit models (up to about 4,300 files for a source folder move) until it ends; not measured. (Verified later with the replay below: the suite passes with the cache.)

### Performance: the history replays the verified steps (2026-12-19)

- **Observed:** `history()` ran backward's step again for every link of the lineages, each of them already run on a scratch history when the walk verified it (19% of forward's samples).
- **Changes:** `MethodTrackerChangeHistory` (shared class, approved 2026-12-19) gains a package-private constructor taking the `ChangeHistory` to write to; the public constructor passes a new one, so its behaviour is unchanged. `MethodForwardWalk` runs each step on a scratch history whose graph records the calls made to it from outside (`addChange`, `addNode`, `handleAdd`, `handleRemoved`, `connectRelatedNodes`), and `history()` makes the same calls, in order, on the history's graph instead of running the step again; it also adds the step's report counts.
- **Inference (why it is exact):** backward's step decides what it writes from the models only: it reads neither the graph nor the queue of its change history, and the history's method name and line are only used to find the start method. Each replayed call runs `ChangeHistory`'s own logic on the real graph with the same arguments, and `ChangeFactory.build()` makes new changes on every call.
- **Results:** the 199 histories alone (scratch driver, one JVM): 684 s → 584 s; 199 of 199 identical to those before both performance changes of this section and the previous one (VERIFIED). `mvn -q test -Dtest=MethodForwardOracleTest`: 199 tests, 0 failures, 309.8 s, with the commit model cache (VERIFIED). `mvn -q test -Dtest=MethodOracleTest`: 202 tests, 0 failures (VERIFIED).
- **NOT VERIFIED:** online forward (clones); the memory the recorded steps keep until the walk ends.

## 9. Implementation spec and plan (approved 2026-12-19)

### 9.1 Spec

- **Goal:** forward method tracking: given a method at a past commit S (file, name, line) and an end commit E, produce the method's change history from S to E. It must equal backward tracking's history of the same method started at E, change for change (same change types, same commits), online and local.
- **Scope:** methods only; online (`build...` on a repository) and local (`oracle/commits`, for the oracle tests).
- **Non-goals:** blocks, variables, attributes, classes, blame, REST; the 3 method histories without exactly one `introduced` entry (excluded from the forward test and listed); RefactoringMiner changes.
- **API:** `MethodTracker.Builder.endCommitId(String)`, `buildForward()` and `buildForwardWithLocalFiles()`; the start is given by `startCommitId`, `filePath`, `methodName`, `methodDeclarationLineNumber` as for backward. The result is a `History<Method>` like backward's.
- **Behaviour:**
  - the commit walk of section 5 (steps 1 to 5);
  - **propose and verify:** at each stepped commit C, forward proposes the method's successor in C (same identity, same signature, or a candidate from RefactoringMiner's diff of C against its first parent) and **verifies** it by running backward's own per-commit step from the candidate at C. A candidate is accepted only if that step leads back to the method forward is tracking; the edges and change types are those of the backward step. This makes forward's change classification backward's by construction;
  - the four forward defects of section 4.3 are handled, each with its own failing test first;
  - lineages a later merge drops get no change (Q5, decided).
- **Example:** okhttp `RealCall.execute`, from its `introduced` entry (`c8e37ce1`, `Dispatcher.java`) to `5224f304`: the history has the oracle's changes, including `body change` at `b72c9567` and none at merge `ff622aff`.
- **Acceptance criteria:**
  - **AC1:** `MethodForwardOracleTest` (new): for each of the 199 histories with one `introduced` entry, forward from that entry (commit, `elementFileAfter`, name, `elementStartLineAfter`) to the oracle start commit gives exactly the oracle's change keys; TP equals backward's TP in `*-expected.txt`, FP = FN = 0;
  - **AC2:** online forward and local forward give identical histories on the 199 cases (as for backward, section 2.3);
  - **AC3:** backward is unchanged: `MethodOracleTest` 202/202, and online and local backward histories identical on all 202 cases;
  - **AC4:** no oracle expectation, expected file or experiment CSV changes; `pom.xml` is not committed.
- **Shared code (needs approval):** `MethodTrackerImpl` and `MethodTrackerWithLocalFilesImpl` (the method's own backward trackers): their per-commit step is extracted into a method that the loops and forward both call, with no behaviour change; `BaseTracker`/`BaseTrackerWithLocalFiles`: list queries forward needs (section 5); `MethodTracker` (public API, additions only). No `Change` type is added.

### 9.2 Plan (each step: its test first, run and seen failing, then the code)

1. **Forward oracle test and API.** `ForwardCase` derives each case from the oracle at test time; `MethodForwardOracleTest` compares keys with backward's expected counts; the builder gains `endCommitId`, `buildForward()`, `buildForwardWithLocalFiles()` (stub: throws). Test: `mvn -q test -Dtest=MethodForwardOracleTest` fails on every case.
2. **Extract backward's per-commit step** in both backward trackers, behaviour unchanged. Test: `MethodOracleTest` 202/202 and the online-vs-local comparison (0 differences), before and after.
3. **List data for local mode.** A list provider interface: online answers with git (`git log E -- F`, "descends from S", R of step 4); a test-scope recorder runs the online provider on the clones and stores its answers per case under `src/test/resources/method-forward/`; local reads them. Test: a unit test that the local answers equal the online ones for two cases.
4. **Forward walk in one file:** section 5 steps 1, 2 and 5 with the no-change, merge-rule and body/documentation successors, verified by the backward step. Test: `MethodForwardOracleTest` passes for the cases whose method never leaves its file nor changes signature (the count is reported).
5. **Refactorings:** candidates from the diff of C (rename, signature changes, moves, container changes, extract/inline sources), verified by the backward step; the defects of section 4.3, each with a failing test. Test: more `MethodForwardOracleTest` cases pass; each defect test.
6. **Earlier files:** section 5 steps 3 and 4. Test: the 17 cases of section 3 pass.
7. **Lineages a merge drops** (Q5). Test: jetty `HttpTransportOverHTTP2.send` passes.
8. **Online forward:** the same walk with the git list provider. Test: AC2 on all 199 cases (background run).
9. **Completion:** AC1 to AC4, the full diff and line-ending checks; progress log entry for every step (section 8).
