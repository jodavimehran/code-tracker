# Forward tracking: apply the merge rule before building the commit model

Status: spec and plan approved on 2026-12-21 ("Make the spec and start implementing it"). Branch `forward-early-merge-rule`, from `master` at `96d0d03fe12`.

## Evidence

### Observed facts

- At a commit that changes, moves or removes a followed method, the forward walk searches for its successors in `MethodForwardWalk.proposeSuccessors` (`MethodForwardWalk.java:467-512`). It tries, in this order:
  1. methods of the same file with the same identity apart from body, documentation or annotations (line 470);
  2. the same signature in files the commit adds, which needs the commit model (`source.commitModel`, line 476);
  3. the diff of the file (line 489);
  4. files moved unchanged to another source folder (line 497);
  5. files renamed as modules (line 501);
  6. the merge rule: if backward's step from a method of the file is `IN_NON_FIRST_PARENT`, the first parent's lineage ends here and the search returns no successor (line 505);
  7. the diff of the whole commit (line 509).
- Commit `216d9d9902b` ("Speed up the successor search of forward method tracking") put the merge rule before step 7. Steps 2, 4 and 5 still need the commit model before the rule is reached.
- `AbstractTracker.CommitModel` holds the content of every file the commit changes, before and after. Against the first parent of a Linux kernel merge that can be thousands of files (`git diff --name-only <merge>^1 <merge>`).
- Profile of `master` on the 11 Linux kernel functions (`ForwardProfile`, one run, 461 s in total): the commit models take 107 s, 78 s in function 01 and 24 s in function 11. Backward takes 107 s for all 11 functions in the same run.
- A trace of functions 01 and 11 shows where they come from:

  | Function | Merge | Files changed against the first parent | Commit model | Backward's step from the method of the file |
  |---|---|---|---|---|
  | 01 | `53a2ebaaabc1` | 10,697 | 72.6 s | `IN_NON_FIRST_PARENT` |
  | 11 | `d254117099d7` | 6,181 | 26.5 s | `IN_NON_FIRST_PARENT` |

  In both cases the step of step 1 already says `IN_NON_FIRST_PARENT`. The search then builds the commit model and ends at step 6 with no successor.
- Prototype (the rule applied right after step 1, scratch code on `master`):
  - 11 kernel functions: 513.7 s → 371.7 s (01: 161.3 → 71.5 s, 11: 83.6 → 42.0 s); the rule fired 21 times; all 11 graphs identical to `master`.
  - 199 method oracle histories, online against the clones: 1,084 s → 1,090 s; fired 19 times; all graphs and reports identical.
  - 199 method oracle histories, local cache: 475 s → 506 s; fired 19 times; all graphs and reports identical. The system was low on memory during this run.
- Backward tracking (`MethodTrackerImpl`) is not involved: forward replays backward's steps through `MethodForwardWalk.Source.backwardStep`, and the step is cached per commit and method (`recordedStep`), so asking for it earlier adds no work.

### Inferences

- When backward's step from the method of the file at a merge is `IN_NON_FIRST_PARENT`, backward follows the merge's other parent for that method. A forward successor of the first parent's method would then have to be another method of the merge whose backward step leads to the first parent's method. Steps 2–5 can only return such a method.
- In the oracle and kernel runs that case never occurred: applying the rule earlier changed no graph in 21 + 19 firings.

### Assumptions

- No method of a merge, other than the one in the file whose step is `IN_NON_FIRST_PARENT`, has a backward step that leads to the first parent's method. If this is wrong, forward drops an edge that backward has. Checked only by the oracle (199 histories) and the 11 kernel functions; not proved.

### Unresolved questions

- None.

## Goal

Forward tracking no longer builds the model of a whole commit at a merge where backward's step from the method of the file already says the method came from another parent. This removes most of the commit-model time on the Linux kernel (about 100 of 107 s in the profile).

## Scope and non-goals

- In scope: the order of the successor search in `MethodForwardWalk`, used by both forward trackers (online and local cache).
- Not in scope: the commit list (`log`, options 2a/2b/2c), the replayed backward steps, the other steps of the search, backward tracking, the oracle data.

## Behaviour

- In `proposeSuccessors`, when step 1 finds no verified successor and backward's step from one of its candidates is `IN_NON_FIRST_PARENT`, the search returns no successor at once. The commit model is not built.
- The existing rule after step 3 stays, for candidates that only the diff of the file proposes (the case `216d9d9902b` needed).
- Example: method `m(){a();}` in `A.java`; on a side branch its body becomes `b();`; on master another method changes; the merge takes `m(){b();}`. Forward from the first commit follows `m` to the side commit (body change). At the merge, the first parent's `m(){a();}` has no successor (backward follows the other parent), and the commit model of the merge is not built. The history equals backward's from the merge.
- Edge case: a non-merge commit never has `IN_NON_FIRST_PARENT`, so nothing changes for it.

## Acceptance criteria

1. A new test in `MethodForwardSkipTest` builds the example above. It asserts that forward does not request the commit model of the merge and that forward's graph equals backward's. It fails on `master` because the commit model is requested, and passes after the change.
2. `MethodForwardSkipTest` and `MethodForwardRenamedFileTest` pass.
3. `MethodForwardOracleTest` passes 199/199.
4. The 199 oracle histories tracked online against the clones give the same graphs and reports as `master`.
5. The 11 kernel functions give the same graphs and reports as `master`, and their times are reported next to `master`'s.
6. `mvn test` passes with no new failures.

## Impact on shared code

None. `MethodForwardWalk` and `MethodForwardSkipTest` are forward tracking's own classes. Backward tracking, the oracle classes and `pom.xml` are not changed.

## Research impact

Forward tracking is not part of the published evaluations (FSE 2022, TSE 2024), and backward tracking does not change. The change could alter a forward history only in the case named under Assumptions; criteria 3–5 check it.

## Plan

1. **RED.** `CountingSource` in `MethodForwardSkipTest` counts commit models by commit. Add the test of criterion 1. Run `mvn -q test -Dtest=MethodForwardSkipTest`: it must fail on the commit-model assertion only.
2. **GREEN.** In `MethodForwardWalk.proposeSuccessors`, apply the merge rule to the candidates of step 1 before the commit model is built. The rule is one private method used at both places, so the code is not duplicated. Run `mvn -q test -Dtest=MethodForwardSkipTest,MethodForwardRenamedFileTest`.
3. **Oracle.** `mvn -q test -Dtest=MethodForwardOracleTest` in the background.
4. **Online and kernel.** Build the classes and run the scratch measurement (`FwdBaseline online` and `FwdBaseline linux`); compare graphs with `master`'s results with `cmpdir.py`; report times.
5. **Full suite.** `mvn test` in the background; compare failures with `master`.
6. **Report** each criterion as VERIFIED, NOT VERIFIED, FAILED or ASSUMED. Commit and push only when asked.

## Progress

- 2026-12-21: spec and plan written.
- Step 1 (RED): `CountingSource` counts commit models; new test `mergeWhoseOtherParentHasTheMethodNeedsNoCommitModel`. On `master` it failed on the commit-model assertion only (`commit models {<merge>=1}`); the other 5 tests passed.
- Step 2 (GREEN): `inNonFirstParent` applied to step 1's candidates before the commit model, and to the candidates of the diff of the file at the old place; the list that only fed the old check (`inFile.addAll(proposedInFile)`) is gone. `MethodForwardSkipTest` 6/6, `MethodForwardRenamedFileTest` 1/1.
- Step 3: `mvn -q test -Dtest=MethodForwardOracleTest`: 199 tests, 0 failures, 0 errors (252 s).
- Step 4: 11 kernel functions: graphs and reports identical to `master` (11/11). Times (s, one run, under memory pressure): 01 76.2, 02 18.8, 03 26.0, 04 13.3, 05 44.8, 06 63.2, 07 39.3, 08 10.5, 09 23.0, 10 58.0, 11 44.8; total 417.9 against 513.7 on `master`. Online oracle: 199/199 graphs and reports identical to `master` (1,126 s against 1,084 s).
- Step 4, timing: the run above came right after other large JVMs; a second run gave the same (414.7 s), and the functions where the rule never fires were slow in both. Run back to back, 04 and 02 take the same time with `master` and with the branch (5.5 s and 14.3 s, twice each), so the slowness came from the file cache, not from the change. Timed again with `master` and the branch alternating per function (s): 01 168.8 → 75.7, 02 14.3 → 14.4, 03 25.4 → 25.5, 04 5.5 → 5.6, 05 44.2 → 42.4, 06 60.9 → 61.1, 07 38.3 → 38.2, 08 7.8 → 8.0, 09 21.2 → 21.4, 10 61.8 → 56.2, 11 74.5 → 44.8; total 522.6 → 393.1 (−25%). Graphs and reports identical between the two and with `master`'s earlier results. Against backward tracking (116.0 s for the 11 functions, taken from PR #235, not measured again), forward goes from 4.5× to 3.4×.
- Step 5: the first `mvn test` was stopped by Claude Code for low system memory; rerun alone: 3,750 tests, 0 failures, 0 errors, 63 skipped (`master` has 3,749; the new test is the difference). BUILD SUCCESS.
- 2026-12-22, follow-up: the rule for the candidates of the diff of the file (step 6) is now also applied before the commit model. Tracking `copy_process` (`kernel/fork.c`) forward from `9fb72010` to `9fd99788` took 1,375 s, against 61 s backward. At the merge `b2aaf8f7`, which adds 5,003 files and deletes 4,577 against its first parent, the side branch had added a parameter to `copy_process`, so step 1 had no candidate and the commit model was built. Forward now takes 140 s (kernel test, one run). Test: `mergeWhoseOtherParentChangedTheSignatureNeedsNoCommitModel`, which failed before the change. The 199 forward oracle histories, local cache and online, give the same graphs and reports as `master`. The 12 functions of `LinuxKernelMethodTrackerTest` pass.
