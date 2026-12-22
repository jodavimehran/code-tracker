# Method tracking: deleted methods, header files and grafted clones

Status: **approved and implemented 2026-12-21.** Tier 4 (tracking behaviour of the method trackers). Builds on `docs/skip-untouched-commits.md`, `docs/forward-skip-untouched-commits.md` and #238. Other element types are not changed.

## 1. Forward tracking of a deleted method

**Before.** Forward tracking threw `IllegalStateException: no lineage ... reaches the end commit` when the method was deleted before the end commit.

**Now**
- The history is backward's history from the parent of the deleting commit, followed by one `removed` change at the deleting commit.
- If any lineage reaches the end commit, the history is the same as before and has no `removed`.
- With several removals, the newest one from which backward's own list leads to the method counts.
- A merge that only brings a deletion made on a side branch (another parent already lacks the method) is not credited; the side-branch commit is.
- A method deleted and later added again ends at the deletion, as backward's history of the second method starts where it is added.
- Any other failure still throws.

**Meaning.** `removed` says that no successor was found in that commit. A move that backward's step does not match is also reported as `removed`.

**Search for a deleted file** (`firstDeletion`). It looked up the file in the trees of every commit between the start and the end. It now skips the commits that the changed-path filters of the commit-graph rule out, and opens one object reader. `cachefiles_adjust_size` forward: 170 s → 21 s (single runs).

## 2. A defect of the forward skip (#235)

The skip compared a commit only with its first parent. When a side branch deletes a method and the merge keeps it, the commits of the main branch that come between them in the list were skipped, and the method was lost: an exception on `master`, and a wrong `removed` with section 1. The last commit stepped is now compared with the parent as well. Test: `functionDeletedOnASideBranchButKeptByTheMergeIsNotRemoved`.

## 3. Header files

The functions of `.h` files are skipped like those of `.c` files. Always parsed, as before:
- a header with a declaration of a namespace, before or after the commit, as it changes the identity of a function without touching its lines;
- the methods of a class in a header;
- other C++ files.

The word `namespace` alone does not count: `include/linux/sched.h` has it in a comment.

## 4. Grafted clones

With a `.git/info/grafts` file, `GraftRevWalk` made its own object for every commit, which turned the commit-graph off. Only the grafted commits get one now. git writes no commit-graph while the grafts file exists; `README.md` has the steps.

## 5. Verification

RefactoringMiner `3.2.2-SNAPSHOT` at `9480b72a19` (local `pom.xml` change, not committed). `master` is the code of #238. Graphs are compared with nodes, edges and changes, and with the report counters. Times are single runs.

- VERIFIED: the 202 backward and 199 forward method oracle histories, local cache and online: identical to `master`, none missing.
- VERIFIED: 11 kernel functions, backward and forward, clone with a commit-graph: identical to `master`. Backward 63.8 s on `master`, 57.4 s now; forward 84.4 s and 87.3 s. No gain is expected here (`.c` files, no grafts).
- VERIFIED: deleted methods. 24 candidates from the kernel (16), checkstyle (4) and hibernate-orm (4). 14 are deleted (9 and 5): forward to HEAD equals backward from the parent of the deletion, plus the `removed` change. In the other 10 forward reaches a method of the end commit and reports no `removed`.
- VERIFIED: 27 functions of 14 kernel headers. Backward: identical to `master`. Forward: identical, 224 s → 118 s over the 25 functions that finish. Forward equals backward in 21 of the 25; the other 4 differ in the same way on `master` (section 6). Of the other two, one is not found in its file and one runs out of memory (section 6), with either version.
- VERIFIED: a kernel clone with two grafts and a commit-graph. `resume_target_kernel` (back to 2003) backward 25.9 → 11.9 s, forward 38.9 → 16.0 s; `symbol_put_addr` (back to 2002) backward 54.0 → 39.8 s, forward 45.9 → 33.6 s. Identical to `master`, and forward equals backward.
- VERIFIED: `mvn test`: 3,775 tests, 0 failures, 0 errors, 63 skipped (the classes `@Disabled` on `master`), run in two halves with 4 GB heaps. `MethodOracleTest` 202/202, `MethodForwardOracleTest` 199/199, `BlockOracleTest` 1,280, `VariableOracleTest` 1,416, `AttributeOracleTest` 480.
- NOT VERIFIED: `filemap_write_and_wait` forward, which runs out of memory on `master` and now (section 6); headers of C++ projects, beyond the unit tests; the blame tests (disabled on `master`).

## 6. Known limits

- Forward tracking of a deleted function can still take about a minute on the kernel (`ntfs_bio_end_io` and `ocfs2_get_dentry_osb`: 67 s). Changed-path filters do not help with merges that change more files than a filter holds.
- `filemap_write_and_wait` (`include/linux/pagemap.h`) forward runs out of memory, also with 9 GB, on `master` as well. Backward completes. Not investigated.
- Forward differs from backward for 4 header functions, on `master` as well. `_msecs_to_jiffies` has three definitions, and forward gives extra end nodes. For `irq_force_affinity`, `dma_unmap_sg_attrs` and `do_raw_spin_unlock` forward follows another declaration or definition with the same name and misses backward's path. Not investigated further.
- The local-cache forward tracker has no recorded data for deleted methods, and does not know the other parents of a merge.

## 7. Deviations from the approved plan

1. Only a declaration of a namespace blocks the skip of a header, not any use of the word.
2. The methods of classes in headers are not skipped.
3. A method deleted and added again gets a `removed` change; the plan expected none.
4. Section 2 was not in the plan: found while testing section 1, which would have reported wrong removals without it.
5. The faster search for a deleted file was not in the plan.
