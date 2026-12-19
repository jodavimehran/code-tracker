# Spike: forward tracking (past → present)

Status: **walk of section 5 approved 2026-12-18; checks A1 to A3 done (section 5.1); step 1 (method oracle line ranges) done, not committed (section 8).** Rewritten 2026-12-19 on branch `forward-tracking` (from `master` `209c866fa15`, after PR #230).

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
- **Q4:** should v1's walk-independent pieces (sections 4.2 and 4.3) be restored from the bundle, or rewritten?
- **Q5:** forward and lineages a merge drops (section 5, open point): confirm that forward must match backward here too, so that jetty `send` gets no change at the four main-branch commits.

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
