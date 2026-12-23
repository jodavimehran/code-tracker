package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.codetracker.element.Attribute;
import org.codetracker.element.Method;
import org.eclipse.jgit.diff.EditList;
import org.junit.jupiter.api.Test;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import gr.uom.java.xmi.UMLAttribute;
import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLOperation;

/** The diff check that lets backward method tracking skip a commit without parsing it. */
public class UntouchedMethodCheckTest {
	private static final String OLDER = String.join("\n",
			"package p;",          // 1
			"",                    // 2
			"class A {",           // 3
			"    @Deprecated",     // 4
			"    void m() {",      // 5
			"        a();",        // 6
			"        b();",        // 7
			"    }",               // 8
			"",                    // 9
			"    void n() {",      // 10
			"    }",               // 11
			"}",                   // 12
			"");

	private final UntouchedMethodCheck check = new UntouchedMethodCheck();

	private static List<UntouchedMethodCheck.Lines> lines(int... startEnd) {
		UntouchedMethodCheck.Lines[] lines = new UntouchedMethodCheck.Lines[startEnd.length / 2];
		for (int i = 0; i < lines.length; i++)
			lines[i] = new UntouchedMethodCheck.Lines(startEnd[2 * i], startEnd[2 * i + 1]);
		return Arrays.asList(lines);
	}

	private static String replace(String text, String from, String to) {
		if (!text.contains(from))
			throw new IllegalArgumentException(from);
		return text.replace(from, to);
	}

	@Test
	public void sameTextKeepsTheLines() {
		assertEquals(lines(4, 8), check.linesInOlder(OLDER, OLDER, lines(4, 8)));
	}

	@Test
	public void editInsideTouches() {
		String newer = replace(OLDER, "        a();", "        c();");
		assertNull(check.linesInOlder(OLDER, newer, lines(4, 8)));
	}

	@Test
	public void insertionInsideTouches() {
		String newer = replace(OLDER, "        a();\n", "        a();\n        x();\n");
		assertNull(check.linesInOlder(OLDER, newer, lines(4, 9)));
	}

	@Test
	public void removalInsideTouches() {
		String newer = replace(OLDER, "        a();\n", "");
		assertNull(check.linesInOlder(OLDER, newer, lines(4, 7)));
	}

	@Test
	public void removalRightBeforeTheFirstLineTouches() {
		//the annotation of the method in the older version, removed by the commit
		String newer = replace(OLDER, "    @Deprecated\n", "");
		assertNull(check.linesInOlder(OLDER, newer, lines(4, 7)));
	}

	@Test
	public void removalRightAfterTheLastLineTouches() {
		String newer = replace(OLDER, "    }\n\n    void n() {", "    }\n    void n() {");
		assertNull(check.linesInOlder(OLDER, newer, lines(4, 8)));
	}

	@Test
	public void editOfAnotherMethodLeavesTheLines() {
		String newer = replace(OLDER, "    void n() {\n    }", "    void n() {\n        z();\n    }");
		assertEquals(lines(4, 8), check.linesInOlder(OLDER, newer, lines(4, 8)));
	}

	@Test
	public void insertionRightBeforeTheFirstLineLeavesTheLines() {
		//a line of the newer version outside the method's lines: margin 0
		String newer = replace(OLDER, "class A {\n", "class A {\n    int f;\n");
		assertEquals(lines(4, 8), check.linesInOlder(OLDER, newer, lines(5, 9)));
	}

	@Test
	public void linesShiftByTheLinesRemovedAbove() {
		String newer = replace(OLDER, "package p;\n\n", "");
		assertEquals(lines(4, 8), check.linesInOlder(OLDER, newer, lines(2, 6)));
	}

	@Test
	public void linesShiftByTheLinesInsertedAbove() {
		String newer = replace(OLDER, "package p;\n", "package p;\n\nimport a.B;\nimport a.C;\n");
		assertEquals(lines(4, 8), check.linesInOlder(OLDER, newer, lines(7, 11)));
	}

	@Test
	public void anyTouchedRangeTouches() {
		//the method's lines are left alone, but the class declaration (a context line) is renamed
		String newer = replace(OLDER, "class A {", "class B {");
		assertNull(check.linesInOlder(OLDER, newer, lines(3, 3, 4, 8)));
	}

	@Test
	public void eachRangeShiftsOnItsOwn() {
		String newer = replace(replace(OLDER, "package p;\n", "package p;\nimport a.B;\n"), "    @Deprecated\n", "\n    @Deprecated\n");
		assertEquals(lines(1, 1, 4, 8), check.linesInOlder(OLDER, newer, lines(1, 1, 6, 10)));
	}

	@Test
	public void movedMethodTouches() {
		//the method moved after n(), unchanged: the diff removes and inserts it
		String m = "    @Deprecated\n    void m() {\n        a();\n        b();\n    }\n\n";
		String newer = replace(replace(OLDER, m, ""), "    void n() {\n    }\n", "    void n() {\n    }\n\n" + m.substring(0, m.length() - 2) + "\n");
		assertNull(check.linesInOlder(OLDER, newer, lines(7, 11)));
	}

	@Test
	public void loneCarriageReturnIsNeverSkipped() {
		//JGit's diff splits lines at \n only, while the parsers also end a line at a lone \r
		String older = replace(OLDER, "        b();\n", "        b();\r");
		assertNull(check.linesInOlder(older, older, lines(4, 7)));
	}

	@Test
	public void carriageReturnLineFeedIsSkipped() {
		String older = OLDER.replace("\n", "\r\n");
		String newer = replace(older, "package p;\r\n\r\n", "");
		assertEquals(lines(4, 8), check.linesInOlder(older, newer, lines(2, 6)));
	}

	@Test
	public void noLinesTouch() {
		assertNull(check.linesInOlder(OLDER, OLDER, Collections.emptyList()));
	}

	@Test
	public void skipCarriesTheLinesToTheParent() {
		//the commit's version is the carried one; the commit inserted two lines above the method
		String parent = OLDER;
		String commit = replace(OLDER, "package p;\n", "package p;\nimport a.B;\nimport a.C;\n");
		UntouchedMethodCheck.Carried carried = new UntouchedMethodCheck.Carried(commit, lines(6, 10));
		UntouchedMethodCheck.Carried next = check.skip(carried, commit, parent);
		assertEquals(parent, next.content);
		assertEquals(lines(4, 8), next.lines);
	}

	@Test
	public void skipGoesThroughAnotherCarriedVersion() {
		//the carried version is not the commit's (a merge or a side branch between them); both leave the method alone
		String carriedVersion = replace(OLDER, "package p;\n", "package p;\nimport a.B;\n");
		String commit = OLDER;
		String parent = replace(OLDER, "    void n() {\n    }", "    void n() {\n        z();\n    }");
		UntouchedMethodCheck.Carried next = check.skip(new UntouchedMethodCheck.Carried(carriedVersion, lines(5, 9)), commit, parent);
		assertEquals(parent, next.content);
		assertEquals(lines(4, 8), next.lines);
	}

	@Test
	public void noSkipWhenTheCommitTouchesTheMethod() {
		String commit = replace(OLDER, "        a();", "        c();");
		assertNull(check.skip(new UntouchedMethodCheck.Carried(commit, lines(4, 8)), commit, OLDER));
	}

	@Test
	public void noSkipWhenTheCommitsVersionDiffersFromTheCarriedOneAtTheMethod() {
		String carriedVersion = replace(OLDER, "        a();", "        c();");
		assertNull(check.skip(new UntouchedMethodCheck.Carried(carriedVersion, lines(4, 8)), OLDER, OLDER));
	}

	@Test
	public void linesInNewerKeepTheLinesOfTheSameText() {
		assertEquals(lines(4, 8), check.linesInNewer(OLDER, OLDER, lines(4, 8)));
	}

	@Test
	public void linesInNewerShiftByTheLinesInsertedAbove() {
		String newer = replace(OLDER, "package p;\n", "package p;\nimport a.B;\nimport a.C;\n");
		assertEquals(lines(6, 10), check.linesInNewer(OLDER, newer, lines(4, 8)));
	}

	@Test
	public void linesInNewerAreTouchedByAnInsertionRightBeforeTheFirstLine() {
		//an annotation added to the method
		String newer = replace(OLDER, "    @Deprecated\n", "    @Override\n    @Deprecated\n");
		assertNull(check.linesInNewer(OLDER, newer, lines(4, 8)));
	}

	@Test
	public void linesInNewerAreTouchedByARemovalThatLeavesAnAnnotationOnTheMethod() {
		//junit4 a6368e40: the commit removes the method above but keeps its annotation, which then annotates m
		String older = String.join("\n",
				"class A {",          // 1
				"    @Override",      // 2
				"    void c() {",     // 3
				"        x();",       // 4
				"    }",              // 5
				"",                   // 6
				"    void m() {",     // 7
				"        a();",       // 8
				"    }",              // 9
				"}",
				"");
		String newer = replace(older, "    void c() {\n        x();\n    }\n\n", "");
		//the diff seen from the newer version alone leaves the lines alone
		assertEquals(lines(3, 5), check.linesInOlder(newer, older, lines(7, 9)));
		assertNull(check.linesInNewer(older, newer, lines(7, 9)));
	}

	@Test
	public void skipForwardCarriesTheLinesToTheCommit() {
		//the parent's version is the carried one; the commit inserted two lines above the method
		String commit = replace(OLDER, "package p;\n", "package p;\nimport a.B;\nimport a.C;\n");
		UntouchedMethodCheck.Carried next = check.skipForward(new UntouchedMethodCheck.Carried(OLDER, lines(4, 8)), OLDER, commit);
		assertEquals(commit, next.content);
		assertEquals(lines(6, 10), next.lines);
	}

	@Test
	public void skipForwardGoesThroughAnotherCarriedVersion() {
		//the carried version is not the parent's (a merge or a side branch between them); both leave the method alone
		String carriedVersion = replace(OLDER, "package p;\n", "package p;\nimport a.B;\n");
		String commit = replace(OLDER, "    void n() {\n    }", "    void n() {\n        z();\n    }");
		UntouchedMethodCheck.Carried next = check.skipForward(new UntouchedMethodCheck.Carried(carriedVersion, lines(5, 9)), OLDER, commit);
		assertEquals(commit, next.content);
		assertEquals(lines(4, 8), next.lines);
	}

	@Test
	public void noSkipForwardWhenTheCommitTouchesTheMethod() {
		String commit = replace(OLDER, "        a();", "        c();");
		assertNull(check.skipForward(new UntouchedMethodCheck.Carried(OLDER, lines(4, 8)), OLDER, commit));
	}

	@Test
	public void insertedLineWithTheNameWritesIt() {
		//a method m inserted after n, such as one that a revert adds back
		String newer = replace(OLDER, "    void n() {\n    }\n", "    void n() {\n    }\n\n    void k() {\n    }\n");
		assertTrue(check.writesName(OLDER, newer, new HashSet<>(Arrays.asList("k"))));
	}

	@Test
	public void changedLineWithTheNameWritesIt() {
		String newer = replace(OLDER, "        b();", "        k();");
		assertTrue(check.writesName(OLDER, newer, new HashSet<>(Arrays.asList("x", "k"))));
	}

	@Test
	public void otherNamesOrPartsOfNamesAreNotWritten() {
		String newer = replace(OLDER, "        b();", "        kk(); k2();");
		assertFalse(check.writesName(OLDER, newer, new HashSet<>(Arrays.asList("k"))));
	}

	@Test
	public void removedLinesDoNotWriteTheName() {
		String newer = replace(OLDER, "        b();\n", "");
		assertFalse(check.writesName(OLDER, newer, new HashSet<>(Arrays.asList("b"))));
	}

	@Test
	public void loneCarriageReturnAlwaysWritesTheName() {
		String newer = replace(OLDER, "        b();\n", "        b();\r");
		assertTrue(check.writesName(OLDER, newer, new HashSet<>(Arrays.asList("k"))));
	}

	@Test
	public void noSkipForwardWhenTheParentsVersionDiffersFromTheCarriedOneAtTheMethod() {
		String carriedVersion = replace(OLDER, "        a();", "        c();");
		assertNull(check.skipForward(new UntouchedMethodCheck.Carried(carriedVersion, lines(4, 8)), OLDER, OLDER));
	}

	private static final String JAVA = String.join("\n",
			"package p;",                 // 1
			"",                           // 2
			"import x.Y;",                // 3
			"",                           // 4
			"/** Doc of A. */",           // 5
			"public class A {",           // 6
			"    /** Doc of m. */",       // 7
			"    @Deprecated",            // 8
			"    void m() {",             // 9
			"        // inside",          // 10
			"        a();",               // 11
			"    }",                      // 12
			"",                           // 13
			"    int f;",                 // 14
			"",                           // 15
			"    class B {",              // 16
			"        void n() {",         // 17
			"        }",                  // 18
			"    }",                      // 19
			"",                           // 20
			"    abstract void k();",     // 21
			"}",                          // 22
			"");

	private static final String C = String.join("\n",
			"#include <stdio.h>",         // 1
			"",                           // 2
			"/* total of a */",           // 3
			"int total(int a)",           // 4
			"{",                          // 5
			"\treturn a;",                // 6
			"}",                          // 7
			"");

	private static final String CPP = String.join("\n",
			"namespace ns {",             // 1
			"class K {",                  // 2
			"public:",                    // 3
			"    int get() { return 1; }", // 4
			"};",                         // 5
			"}",                          // 6
			"");

	@Test
	public void sameVersionsAreDiffedOnce() {
		//the methods followed in a file ask for the diff of the same versions, in both directions
		String newer = replace(OLDER, "a();", "x();");
		EditList edits = check.diff(OLDER, newer);
		assertEquals(1, edits.size());
		assertSame(edits, check.diff(new String(OLDER), new String(newer)));
		assertEquals(1, check.diff(newer, OLDER).size());
		assertSame(edits, check.diff(OLDER, newer));
	}

	private static final String HEADER = String.join("\n",
			"/* tasks of a namespace */",          // 1
			"int limit;",                         // 2
			"",                                   // 3
			"static inline int total(int a)",     // 4
			"{",                                  // 5
			"\treturn a;",                        // 6
			"}",                                  // 7
			"");

	private static UntouchedMethodCheck.Carried carry(String path, String content, String methodName) throws Exception {
		UMLModel model = GitHistoryRefactoringMinerImpl.createModel(Collections.singletonMap(path, content), Collections.emptySet());
		for (UMLClass clazz : model.getClassList())
			for (UMLOperation operation : clazz.getOperations())
				if (operation.getName().equals(methodName))
					return UntouchedMethodCheck.carry(Method.of(operation, new VersionImpl("1", 0, 0, "")), model, content);
		throw new IllegalArgumentException(methodName);
	}

	@Test
	public void functionOfAHeaderIsCarriedAndSkipped() throws Exception {
		UntouchedMethodCheck.Carried carried = carry("a.h", HEADER, "total");
		assertEquals(lines(4, 7), carried.lines);
		String other = replace(HEADER, "int limit;", "int limit;\nint other;");
		assertEquals(lines(5, 8), check.skipForward(carried, HEADER, other).lines);
		assertEquals(lines(5, 8), check.skip(carried, HEADER, other).lines);
	}

	@Test
	public void headerWithANamespaceIsNeverSkipped() throws Exception {
		//the namespace leaves the lines of the function alone
		String namespace = replace(HEADER, "int limit;\n", "int limit;\nnamespace ns\n{\n") + "}\n";
		assertNull(carry("a.h", namespace, "total"));
		UntouchedMethodCheck.Carried carried = carry("a.h", HEADER, "total");
		assertNull(check.skipForward(carried, HEADER, namespace));
		assertNull(check.skip(carried, HEADER, namespace));
		assertNull(check.skip(carried, namespace, HEADER));
	}

	@Test
	public void methodOfAClassInAHeaderHasNoLines() throws Exception {
		assertNull(linesOf("a.h", "class K {\npublic:\n    int get() { return 1; }\n};\n", "get"));
	}

	private static List<UntouchedMethodCheck.Lines> linesOf(String path, String content, String methodName) throws Exception {
		UMLModel model = GitHistoryRefactoringMinerImpl.createModel(Collections.singletonMap(path, content), new HashSet<>(Collections.singletonList("src")));
		for (UMLClass clazz : model.getClassList())
			for (UMLOperation operation : clazz.getOperations())
				if (operation.getName().equals(methodName))
					return UntouchedMethodCheck.linesOf(Method.of(operation, new VersionImpl("1", 0, 0, "")), model);
		throw new IllegalArgumentException(methodName);
	}

	private static boolean covers(List<UntouchedMethodCheck.Lines> lines, int line) {
		return lines.stream().anyMatch(l -> l.start <= line && line <= l.end);
	}

	@Test
	public void javaMethodLinesWithDocumentationAnnotationsAndContainers() throws Exception {
		List<UntouchedMethodCheck.Lines> lines = linesOf("src/p/A.java", JAVA, "m");
		for (int line : new int[] {1, 6, 7, 8, 9, 10, 11, 12})
			assertTrue(covers(lines, line), "line " + line + " of " + lines);
		for (int line : new int[] {2, 3, 4, 13, 14, 15, 16, 17, 21})
			assertFalse(covers(lines, line), "line " + line + " of " + lines);
	}

	@Test
	public void javaMethodOfAnInnerClassHasTheDeclarationsOfBothClasses() throws Exception {
		List<UntouchedMethodCheck.Lines> lines = linesOf("src/p/A.java", JAVA, "n");
		for (int line : new int[] {1, 6, 16, 17, 18})
			assertTrue(covers(lines, line), "line " + line + " of " + lines);
		for (int line : new int[] {3, 9, 11, 14, 19, 21})
			assertFalse(covers(lines, line), "line " + line + " of " + lines);
	}

	@Test
	public void methodWithoutBodyIsNeverSkipped() throws Exception {
		assertNull(linesOf("src/p/A.java", JAVA, "k"));
	}

	@Test
	public void cFunctionLinesWithItsComment() throws Exception {
		List<UntouchedMethodCheck.Lines> lines = linesOf("src/total.c", C, "total");
		for (int line : new int[] {4, 5, 6, 7})
			assertTrue(covers(lines, line), "line " + line + " of " + lines);
		assertFalse(covers(lines, 1), "line 1 of " + lines);
	}

	@Test
	public void otherLanguagesAreNeverSkipped() throws Exception {
		assertNull(linesOf("src/k.cpp", CPP, "get"));
	}

	private static final String JAVA_ATTRIBUTES = String.join("\n",
			"package p;",                      // 1
			"",                                // 2
			"import q.Q;",                     // 3
			"",                                // 4
			"class A {",                       // 5
			"    void m() {",                  // 6
			"    }",                           // 7
			"",                                // 8
			"    /** The limits. */",          // 9
			"    @Deprecated",                 // 10
			"    private static",              // 11
			"        final int first = 1,",    // 12
			"        second =",                // 13
			"            2;",                  // 14
			"    int third = 3;",              // 15
			"    Object o = new Object() {",   // 16
			"        int hidden = 4;",         // 17
			"    };",                          // 18
			"    enum E {",                    // 19
			"        ONE(1),",                 // 20
			"        TWO(2);",                 // 21
			"        E(int i) {}",             // 22
			"    }",                           // 23
			"    int last = 5;",               // 24
			"}",                               // 25
			"");

	private static final String C_GLOBALS = String.join("\n",
			"int before(void) { return 1; }",  // 1
			"",                                // 2
			"/* the limit */",                 // 3
			"static int",                      // 4
			"limit = 1;",                      // 5
			"",                                // 6
			"int other = 2;",                  // 7
			"",                                // 8
			"int after(void) { return 3; }",   // 9
			"");

	private static UMLModel model(String path, String content) throws Exception {
		return GitHistoryRefactoringMinerImpl.createModel(Collections.singletonMap(path, content), new HashSet<>(Collections.singletonList("src")));
	}

	private static Attribute attribute(UMLModel model, String name) {
		for (UMLClass clazz : model.getClassList()) {
			for (UMLAttribute attribute : clazz.getAttributes())
				if (attribute.getName().equals(name))
					return Attribute.of(attribute, new VersionImpl("1", 0, 0, ""));
			for (UMLAttribute constant : clazz.getEnumConstants())
				if (constant.getName().equals(name))
					return Attribute.of(constant, new VersionImpl("1", 0, 0, ""));
		}
		throw new IllegalArgumentException(name);
	}

	/** Checks that the lines of an attribute are exactly {@code expected}. */
	private static void assertAttributeLines(String path, String content, String name, Integer... expected) throws Exception {
		UMLModel model = model(path, content);
		List<UntouchedMethodCheck.Lines> lines = UntouchedMethodCheck.linesOf(attribute(model, name), model);
		List<Integer> covered = new ArrayList<>();
		for (int line = 1; line <= content.split("\n", -1).length; line++)
			if (covers(lines, line))
				covered.add(line);
		assertEquals(Arrays.asList(expected), covered, name);
	}

	private static UntouchedMethodCheck.Carried carryAttribute(String path, String content, String name) throws Exception {
		UMLModel model = model(path, content);
		return UntouchedMethodCheck.carry(attribute(model, name), model, content);
	}

	@Test
	public void attributeLinesReachUpToThePreviousMember() throws Exception {
		assertAttributeLines("src/p/A.java", JAVA_ATTRIBUTES, "first", 1, 5, 8, 9, 10, 11, 12);
		assertAttributeLines("src/p/A.java", JAVA_ATTRIBUTES, "third", 1, 5, 15);
		//the previous member is an enum
		assertAttributeLines("src/p/A.java", JAVA_ATTRIBUTES, "last", 1, 5, 24);
	}

	@Test
	public void attributeOfASplitDeclarationHasItsModifiersAndType() throws Exception {
		assertAttributeLines("src/p/A.java", JAVA_ATTRIBUTES, "second", 1, 5, 8, 9, 10, 11, 12, 13, 14);
	}

	@Test
	public void enumConstantHasTheDeclarationsOfItsClasses() throws Exception {
		assertAttributeLines("src/p/A.java", JAVA_ATTRIBUTES, "TWO", 1, 5, 19, 21);
	}

	@Test
	public void attributeOfAnAnonymousClassHasNoLines() throws Exception {
		UMLModel model = model("src/p/A.java", JAVA_ATTRIBUTES);
		for (UMLClass clazz : model.getClassList())
			for (UMLAttribute attribute : clazz.getAttributes())
				if (attribute.getName().equals("o")) {
					UMLAttribute hidden = attribute.getAnonymousClassList().get(0).getAttributes().get(0);
					assertEquals("hidden", hidden.getName());
					assertNull(UntouchedMethodCheck.linesOf(Attribute.of(hidden, new VersionImpl("1", 0, 0, "")), model));
					return;
				}
		throw new IllegalArgumentException("o");
	}

	@Test
	public void globalVariableOfCHasItsTypeAndComment() throws Exception {
		assertAttributeLines("src/a.c", C_GLOBALS, "limit", 2, 3, 4, 5);
	}

	@Test
	public void globalVariableDefinedTwiceHasNoLines() throws Exception {
		String twice = "#ifdef X\nint limit = 1;\n#else\nint limit = 2;\n#endif\n";
		UMLModel model = model("src/a.c", twice);
		assertEquals(2, model.getClassList().stream().flatMap(c -> c.getAttributes().stream()).filter(a -> a.getName().equals("limit")).count());
		assertNull(UntouchedMethodCheck.linesOf(attribute(model, "limit"), model));
	}

	@Test
	public void attributeOfAnotherLanguageHasNoLines() throws Exception {
		UMLModel model = model("src/k.cpp", "class K {\npublic:\n    int size = 1;\n};\n");
		assertNull(UntouchedMethodCheck.linesOf(attribute(model, "size"), model));
	}

	@Test
	public void commitThatLeavesTheAttributeIsSkipped() throws Exception {
		UntouchedMethodCheck.Carried carried = carryAttribute("src/p/A.java", JAVA_ATTRIBUTES, "third");
		//Java has one attribute with a name in a class, so a use of the name does not matter
		String parent = replace(JAVA_ATTRIBUTES, "    void m() {\n", "    void m() {\n        third++;\n");
		assertTrue(covers(check.skip(carried, JAVA_ATTRIBUTES, parent).lines, 16));
		assertNull(check.skip(carried, JAVA_ATTRIBUTES, replace(JAVA_ATTRIBUTES, "third = 3", "third = 4")));
		assertNull(check.skip(carried, JAVA_ATTRIBUTES, replace(JAVA_ATTRIBUTES, "package p", "package r")));
	}

	@Test
	public void commitThatMentionsAGlobalVariableOfCIsParsed() throws Exception {
		UntouchedMethodCheck.Carried carried = carryAttribute("src/a.c", C_GLOBALS, "limit");
		String unrelated = replace(C_GLOBALS, "return 3", "return 4");
		String mention = replace(C_GLOBALS, "int other = 2;", "int other = 2;\n\nextern int limit;");
		String partOfAName = replace(C_GLOBALS, "return 3", "return limits");
		assertEquals(carried.lines, check.skip(carried, C_GLOBALS, unrelated).lines);
		assertEquals(carried.lines, check.skip(carried, C_GLOBALS, partOfAName).lines);
		//the name is in a line that the commit removes, or that it adds
		assertNull(check.skip(carried, C_GLOBALS, mention));
		assertNull(check.skip(carried, mention, C_GLOBALS));
		//and it is checked at the next commit too
		UntouchedMethodCheck.Carried next = check.skip(carried, C_GLOBALS, unrelated);
		assertNull(check.skip(next, unrelated, replace(mention, "return 3", "return 4")));
	}
}
