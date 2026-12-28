package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.codetracker.api.Version;
import org.codetracker.element.Class;
import org.junit.jupiter.api.Test;
import org.refactoringminer.api.RefactoringType;
import org.refactoringminer.rm1.GitHistoryRefactoringMinerImpl;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.diff.ExtractClassRefactoring;
import gr.uom.java.xmi.diff.UMLModelDiff;

/** RefactoringMiner reports an extracted superclass as ExtractSuperclassRefactoring or as ExtractClassRefactoring. */
public class ExtractedSuperclassTest {
	private static UMLModel model(Map<String, String> files) throws Exception {
		return GitHistoryRefactoringMinerImpl.createModel(new LinkedHashMap<>(files), new LinkedHashSet<>(Set.of("src", "src/p")));
	}

	@Test
	public void superclassReportedAsExtractedClass() throws Exception {
		UMLModel right = model(Map.of("src/p/A.java", "package p;\nclass A {\n}\n", "src/p/B.java", "package p;\nclass B extends A {\n	int x;\n}\n"));
		UMLModelDiff modelDiff = model(Map.of("src/p/B.java", "package p;\nclass B {\n	int x;\n}\n")).diff(right);
		UMLClass superclass = right.getClassList().stream().filter(c -> c.getName().equals("p.A")).findFirst().get();
		ExtractClassRefactoring refactoring = new ExtractClassRefactoring(superclass, modelDiff.getCommonClassDiffList().get(0),
				Collections.emptyMap(), Collections.emptyMap(), null);
		assertEquals(RefactoringType.EXTRACT_SUPERCLASS, refactoring.getRefactoringType());

		Version currentVersion = new VersionImpl("1", 0, 0, ""), parentVersion = new VersionImpl("0", 0, 0, "");
		Class rightClass = Class.of(superclass, currentVersion);
		Set<Class> leftClasses = new ClassTrackerChangeHistory("p.A", 2).analyseClassRefactorings(List.of(refactoring), currentVersion, parentVersion,
				rightClass::equalIdentifierIgnoringVersion);
		assertEquals(1, leftClasses.size());
		assertTrue(leftClasses.iterator().next().isAdded());
	}
}
