# Forward tracking: a commit list bounded by the file's history, and one model per file version

Status: spec and plan approved on 2026-12-21 ("yes"), without new runs of the online oracle and the 11 Linux kernel functions, which were measured on the prototype. Branch `forward-bounded-list-shared-models`, from `master` at `3f45d89a2e9`.

## Evidence

### Observed facts

- The online forward source (`MethodForwardGitSource`) gives the walk, for a file, the commits of `git log E -- F` that are S or descend from S (`docs/forward-tracking-spike.md`, section 5). On `master` it computes the descendants of S by walking every commit between S and E. For function 01 of the Linux kernel that is 1.29 million commits, 4.5 to 13 s per list.
- A comparison over the 27 lists of the 11 kernel functions: the exact lists took 182.0 s, `git log S..E -- F` 28.5 s. No commit of an exact list was missing from `S..E`, which had 12 extra commits.
- Those extra commits matter. With `S..E` alone, 16 of the 199 oracle histories changed (javaparser, spring-boot, spring-framework). Commits of branches older than S reach the list, and at such a commit the method is missing, so the walk's lineage is no longer present.
- A step of backward (`MethodTrackerImpl.backwardStep`) parses the file at the commit and at its parent through the protected `getUMLModel`. The walk had parsed most of those versions already: in a profile of `master`, 420 of the 466 parses inside steps (90%). Function 01 made about 5 parses per commit, while backward makes 2.
- The walk's diff of a file also parsed both versions again (`freshLeft`/`freshRight`). RefactoringMiner's `UMLModel.diff` writes one flag on the models it compares (`markClassesDeclaredInSeveralSourceFolders`), computed from the model's own classes. A check on 18 file pairs (11 from `kernel/fork.c`, 7 from checkstyle) found the model fingerprints unchanged after a diff, and a repeated diff equal to the first and to a diff of fresh parses.

### Inferences

- If a commit descends from S, its path to S in the full graph has a path to S in the file's simplified history, unless git pruned an edge of a merge that is TREESAME to one parent. So the descendants of S among the commits that change the file can be found on the file's history from E.
- Sharing the models is safe because the diff does not change them in a way that a later diff or step reads.

### Assumption

- No commit of a list descends from S only through a pruned merge edge. Such a commit would be missing from the list. It did not occur in the 199 oracle histories and the 11 kernel functions, where all graphs are identical to `master`. If it occurs, the history misses the changes of that commit.

## Spec

Goal: the online forward tracker on the Linux kernel close to backward's time, with the same graphs.

- **Commit list** (`MethodForwardGitSource.log`): the rule stays "the commits of `git log E -- F` that are S or descend from S". The descendants of S are found on the file's simplified history from E, with S's parents marked uninteresting. S is in the list when that history has it, as `git log E -- F` would. When that history does not have S, for example when the file is gone at E, the exact walk is used as before.
- **Models**: the online source parses each file version once per walk. The walk, its diffs and backward's steps read that model: the source's backward tracker overrides `getUMLModel` for single-file requests.

Non-goals: `MethodTrackerImpl`, `MethodForwardWalk`, the local-cache forward tracker, backward tracking, oracle data, `pom.xml`.

Acceptance criteria:

1. A commit of a branch forked before S and merged after S, which changes the file, is in no list, and the graph equals backward's (`MethodForwardSkipTest.commitOfABranchOlderThanTheStartIsNotInTheList`).
2. When the file is gone at E (moved on a merged branch), the file's list from E is empty, and the graph equals backward's (`fileMovedAwayOnAMergedBranchGivesAnEmptyList`).
3. Each version of the file is parsed once (`eachVersionOfTheFileIsParsedOnce`).
4. `mvn test` passes.

## Plan

1. Make the source build its backward tracker and parse through one method (no behaviour change).
2. RED: the three tests above. The first two pass on `master`: they guard the new list. The third fails.
3. GREEN: the bounded list and the shared models.
4. Check that the guards fail with the prototype's two bugs: no descendant filter, and S always added.
5. `mvn -q test -Dtest=MethodForwardSkipTest,MethodForwardRenamedFileTest`, then `mvn test`.

## Measurements (prototype, before this branch)

Prototype: the same list and model sharing, as scratch classes compiled over `master` at `3f45d89a2e9`. One run of each, not alternated.

11 Linux kernel functions, online, graphs and reports identical to `master` for all 11:

| Function | `master` (s) | This change (s) | Backward, from #235 (s) |
|---|---|---|---|
| 01 | 75.7 | 33.0 | 28.4 |
| 02 | 14.4 | 6.7 | 4.5 |
| 03 | 25.5 | 15.7 | 12.5 |
| 04 | 5.6 | 2.2 | 2.9 |
| 05 | 42.4 | 19.6 | 7.2 |
| 06 | 61.1 | 32.9 | 12.0 |
| 07 | 38.2 | 21.0 | 12.5 |
| 08 | 8.0 | 3.1 | 4.3 |
| 09 | 21.4 | 10.9 | 6.2 |
| 10 | 56.2 | 26.1 | 15.6 |
| 11 | 44.8 | 21.9 | 9.7 |
| **All** | **393.1** | **193.1** | **116.0** |

The list used the file's history in all 27 lists. It dropped 13 commits of older branches.

199 method oracle histories, online against the clones: graphs and reports identical to `master` for all 199, in 947 s (`master` took 1,084 to 1,126 s in earlier runs). 1,193 lists used the file's history and 56 fell back to the exact walk.

Of the 193 s, the list alone gives 393.1 → 249.2 s (144 s) and the shared models 56 s more.

## Progress

- 2026-12-21: steps 1 to 4 done; the guards fail with each prototype bug (VERIFIED).
