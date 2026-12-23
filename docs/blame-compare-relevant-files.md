# Spec: compare only the relevant files when blame looks for a class in the whole commit

Status: **approved and implemented 2026-12-22**; results in the last section. Tier 4 (blame results could change if a rule is wrong).

## 1. Evidence

All measurements: online `FileTrackerImpl`, `master` at `b513d431c5f`, RefactoringMiner `3.2.2-SNAPSHOT` of 2026-12-22, the 32 cases of `CodeTrackerBlameTest`, compared with their expected files.

**Observed facts**
- F1. When the tracked class is not found in its own file in the parent commit, both blame file trackers parse and compare all changed files of the commit (`FileTrackerImpl.java:453`, `FileTrackerWithLocalFilesImpl.java:476`). In the 32 cases this happens 60 times and takes 104 of 568 s (18%), of which about half is parsing.
- F2. In 8 of the 60 runs the commit has no file on the left side, e.g. the first import of a project (hibernate `7337743c93`, 699 files; ant `d1064deab4`, 756 files). All files are parsed, only to conclude that the class is new.
- F3. Comparing only the renamed file changes 6 of the 32 outputs, and 5 when it is not used for classes that gained members. The wrong lines are:
  - mostly imports, in 4 cases: another class moved in the same commit, and the move explains the changed import (jgit `f32b861243`, okhttp `c9a89876de`, junit5 `507e50872c`, javaparser `9c53c2cbc6`);
  - in 1 case the wrong copy of a class: ant `04744d1c38` renames two copies of `DefaultPropertyResolverTest`.
- F4. With the rules of section 4, all 32 outputs are identical, and the step takes 47 s instead of 104 s.
- F5. Timed one process at a time, 11 cases take 113.5 and 112.6 s with the rules, 134.6 and 133.7 s without (16% less). The 11 cases were chosen because most of them could gain.
- F6. A package rename can leave the path unchanged (commons-lang `c6e8f706dc`, 178 files: the folder was renamed earlier), so Git reports no rename for it.

**Inferences**
- I1. With an empty left side no class can be moved, renamed or extracted from another file, so the class is new whichever other files are parsed (F2).
- I2. The average gain over all files is below 16% (F5): a file that never moved gains only if its history starts with a large import.

**Assumptions**
- A1. The rules hold for files other than the 32 on which they were developed. **This is the main risk.** Checked in task 1, before any production code.
- A2. A changed method body never needs a third file, i.e. code moved in from another class and inlined into an existing method of ours. None of the 32 cases shows it; task 1 looks for it. If it occurs, the rule gets one more condition or is dropped.

**Open questions:** none that block the start.

## 2. Goal

Blame parses and compares only the files that can affect the tracked class, with identical output.

## 3. Scope and non-goals

In scope: `FileTrackerImpl` and `FileTrackerWithLocalFilesImpl`, Java files. Always on, no option.

Non-goals: the other trackers, although some have the same step; the comparisons within one file (17% of the time); the "source folder moved" step; parsing in the background; other languages (they keep comparing everything).

## 4. Behaviour

**Rule 1, nothing to compare.** If the commit has no file on the left side, only the tracked file is parsed on the right side.

**Rule 2, relevant files.** The left file is the one with the same path or, if there is none, the one Git reports as renamed to ours. The files compared are:
- the left file and ours;
- every changed file that a changed import of ours refers to (an import present on one side only; static and wildcard imports included), with its renamed or same-path counterpart.

The result is used only if **all** of these hold; otherwise everything is compared, as today:
1. the left file has the same file name as ours, and no other file on the left side has that name;
2. the class is reported as moved, with the same class name;
3. no class of our file gained a method or an attribute, and our file has no new class.

| Example | Result |
|---|---|
| commons-lang `c6e8f706dc`, `DateUtils`: package renamed, 178 files | 1 file pair compared |
| jgit `f32b861243`, `PackWriter`: moved, 145 files | 5 files on each side; imports blamed as today |
| ant `04744d1c38`: two copies renamed | everything compared, as today |
| hibernate `7337743c93`: first import, 699 files | 1 file parsed |

## 5. Acceptance criteria

1. All 32 online and 32 local blame outputs equal their expected files, none of which is changed.
2. For about 20 new files that contain moves, package renames or first imports, the output equals that of `master`.
3. Unit tests cover both rules and each condition that falls back to comparing everything.
4. The timing of F5, repeated with the final code, shows a gain, and no case is slower beyond the noise.
5. No line-ending changes, and the CI build passes.

## 6. Impact on shared code

None. The logic goes into one new package-private class, used by both blame trackers. It calls the existing `getUMLModelPair` and does not change `AbstractTracker`.

# Plan

| # | Task | Files | Check |
|---|---|---|---|
| 1 | Run the prototype on about 20 unseen files and compare it with `master`. **Stop and report if any output differs.** | none (scratch) | outputs identical |
| 2 | Choose the relevant files (rule 2: imports, renames, unique name). Test first. | new `RelevantFiles.java`, new `RelevantFilesTest.java` | `mvn -q test -Dtest=RelevantFilesTest` |
| 3 | Compare them, with rule 1 and the conditions for using the result. Test first: a moved class, a gained method, two copies, an empty left side. | the same two files | the same command |
| 4 | Use it in the online tracker. | `FileTrackerImpl.java` | `mvn -q test -Dtest=CodeTrackerBlameTest` (32 online cases, needs the local clones) |
| 5 | Use it in the local-cache tracker. | `FileTrackerWithLocalFilesImpl.java` | `mvn -q test -Dtest=CodeTrackerBlameWithLocalFilesTest,FileTrackerWithLocalFilesTest` |
| 6 | Repeat task 1 and the timing of F5 with the final code, and read the full diff. | none | criteria 2, 4 and 5 |

No other oracle test is affected: only the two blame file trackers change. CI runs all of them anyway. Commit, push and the PR need separate approval.

# Results

Final code, RefactoringMiner `3.2.2-SNAPSHOT` of 2026-12-22.

- The 32 online and the 32 local blame cases equal their expected files, none of which changed.
- 34 unseen files, chosen at random (fixed seed): 2 from each of 17 projects, each moved in a commit that moves at least 5 files, with 4 to 80 commits. With and without the change, 33 outputs are identical. Blame fails on the other one, a `module-info.java`, with and without the change (`NullPointerException`; not addressed here). With the prototype, a rule was used in 35 of the 72 comparisons of a whole commit.
- Time, one process at a time: the 11 cases of F5 take 102.6 and 100.6 s instead of 133.0 and 123.1 s (21% less, two runs each). The 34 unseen files take 147.7 s instead of 163.7 s (10% less, one run each).
- A1 holds for these files. A2: no output shows code that needed a third file.
