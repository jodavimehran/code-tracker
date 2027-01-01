# AGENTS.md: CodeTracker

Instructions for AI coding agents (Claude Code, Codex, Grok Build, and others) working in this repository.

## Engineering autonomy

Act as an experienced software engineer and research collaborator. Be ambitious about solving the requested problem. For implementation requests, take ownership from investigation through design, implementation, debugging and verification.

- Look for the root cause. Challenge assumptions, including the developer's and your own, when the evidence points elsewhere.
- Explore promising alternatives. If a different design solves the problem better, pursue it within scope and explain the trade-offs.
- Prefer a complete, maintainable solution over a series of minimal patches. Avoid unrelated changes.
- Scale planning to the risk and complexity of the work. Write a formal spec or plan when requested or when it helps the developer make a consequential decision.
- Make technical decisions independently within the requested scope. Adapt your approach as you learn. Ask before expanding scope, breaking compatibility or changing what counts as a correct result.
- Share important discoveries and blockers. At the end, summarize the solution, significant decisions, verification results and remaining limitations.

## Project and research context

CodeTracker reconstructs the history of Java code elements across commits and refactorings. It tracks methods, variables, attributes, classes and blocks, and also handles comments, imports and annotations. **RefactoringMiner** (RM) supplies UML models, statement mappings (`UMLOperationBodyMapper`), comment diffs and refactoring detection.

- Upstream: https://github.com/jodavimehran/code-tracker (Mehran Jodavi and Nikolaos Tsantalis, Concordia University)
- Papers: FSE 2022 (method/variable tracking) and TSE 2024 (block tracking); citations in `README.md`.

## Research integrity and oracle protection

Passing tests alone does not establish that published research results still hold.

- When changing behaviour described in the FSE 2022 / TSE 2024 papers (see `README.md`), check the documented rules and explain any impact on published evaluations.
- Never adjust ground truth to make an implementation pass. Changes to oracle data, expected histories, experimental datasets or published results require explicit approval and written justification.
- Protect `final.csv`, `summary-*.csv` and `detailed-*.csv` under `experiments/`. Keep new datasets and ground truth alongside `training` and `test`, outside both. Their scores are not directly comparable.
- Run tests before full experiments. `*ExperimentStarter` programs clone repositories, can take hours and rewrite results. Run them only with explicit approval.
- Report negative results. Distinguish observations and measurements from assumptions and interpretations. Claim an accuracy gain only after running the relevant experiments and comparing against the established baseline.

## Code map and conventions

| Path | Purpose |
|---|---|
| `src/main/java/org/codetracker/*TrackerImpl.java` | The backward tracking loop for that element. Methods can record a body or documentation change from an identity check. Blocks and variables use RefactoringMiner's statement mappings when the enclosing method changes. Attributes and classes have no body step. Each tracker then tries refactorings in the file, then commit-level refactorings. |
| `src/main/java/org/codetracker/MethodForward*.java` | Forward tracking (past to present), for methods only. Built with `MethodTracker.Builder.buildForward()` or `buildForwardWithLocalFiles()`; the walk is in `MethodForwardWalk`. It reuses the backward trackers' `backwardStep()`, so a change to that step affects both directions. |
| `src/main/java/org/codetracker/*TrackerChangeHistory.java` | How that element is matched and how change edges are recorded. |
| `src/main/java/org/codetracker/element/` | Tracked element types. **Identity = `identifierIgnoringVersion`.** A method's identifier includes its body hash; a block's includes its enclosing method's (or attribute's) identifier, and a variable's its enclosing method's. |
| `src/main/java/org/codetracker/change/` | `Change.Type` enum, `ChangeFactory`, and the change classes. |
| `src/main/java/org/codetracker/blame/` | Refactoring-aware blame built on the trackers. |
| `src/main/java/org/codetracker/experiment/` | Oracle loading and accuracy experiments (`experiments/tracking-accuracy/`). |
| `src/main/resources/oracle/` | Oracle JSON (expected histories). Test expectations are in `src/test/resources/`. |

### Tracking behaviour

- Check the affected `track()`, `blame()` and `buildWithLocalFiles()` paths. They can use different loops or implementations. Trace the builder to see which code the oracle tests exercise.
- In backward tracking, each queued element must be matchable in older commits or its history must end with `handleAdd`. Otherwise the history silently loses its origin.
- A new `Change.Type` needs a unique lower-case title, a change class and a `ChangeFactory` case. REST and the oracle use `Change.Type.get(title)`.
- Follow the module's exception and logging conventions. Preserve enough context to diagnose failures. Never swallow an exception or return an empty history to disguise a failed tracking step.

### Design and compatibility

- Reuse suitable logic in `*TrackerChangeHistory`, `util/` and RM. Introduce shared abstractions when they improve correctness or maintainability.
- Change shared code when it is the right place to solve the problem. For `BaseTracker`, `BaseTrackerWithLocalFiles`, `ChangeHistory`, change types, trackers and oracle loaders, identify affected callers and test for regressions across them.
- Preserve public APIs and behaviour outside the requested change. Match local imports and indentation; avoid unrelated reformatting.
- Prefer Java and existing libraries. For a new dependency, explain the need, alternatives, maintenance status and Java compatibility. Get approval for dependency changes or any edit to `pom.xml`. The RM version is `rm.version`.

## Testing and verification

- Choose tests that demonstrate the intended behaviour. Test-first development works well when the expected result is clear.
- For fixes, reproduce the failure and add a regression test. For features, cover expected behaviour and edge cases with focused unit or integration tests.
- Run the relevant tests. For tracking changes, include the applicable `*OracleTest` classes. These slow, offline tests use the `oracle` submodule cache; run them in the background.
- Investigate each oracle failure: regression, existing limitation, incorrect oracle entry or intentional behaviour change. Never weaken or disable tests or verification mechanisms, skip cases, or change expectations to get a passing result.
- Review the complete diff for unintended changes, generated files and formatting noise. Check that documentation matches the resulting behaviour.
- Report the commands and relevant results, including failures and checks you could not run. For research results, include the dataset and configuration so others can reproduce them.

## Build and Git

### Build and test

- Use Java 11+ and Maven 3.6.3+. Use `mvn` because the wrapper JAR is missing in this checkout.
- Build without tests: `mvn -q -DskipTests install`
- Run one test class: `mvn -q test -Dtest=<TestClassName>` (for example, `mvn -q test -Dtest=MethodOracleTest`).
- Each test run can use up to 12 GB of heap (`-Xmx12g` in `pom.xml`). Run one oracle test class at a time. If the system kills a run for low memory, report it as incomplete, not as a test failure.

### Git and line endings

- Default branch: `master`. Use feature branches; never commit to `master`.
  - **Exception:** when the developer working as the Git user `tsantalis` (the maintainer) explicitly asks for a direct commit to `master`, the agent may make it. This applies to no other account. Every other rule still applies: commit only what was asked, and push only when asked.
- Commit, push or release only when explicitly asked. Keep unrelated files, the `oracle` submodule pointer and generated experiment outputs (`processed-*.csv`, `error-*.json.txt`) out of commits unless specifically requested.
- Check `git ls-files --eol <file>` before editing. Preserve existing CRLF or LF endings, including when copying files across branches. Use LF for new files.
- Before committing, compare `git diff --stat` with `git diff --ignore-cr-at-eol --stat` and investigate differences. Use `--cached` for staged changes.
