package org.codetracker;

import java.util.List;
import java.util.Map;

import org.codetracker.api.CodeElement;
import org.codetracker.api.History.HistoryInfo;
import org.codetracker.element.Annotation;
import org.codetracker.element.BaseCodeElement;
import org.codetracker.element.Class;
import org.codetracker.element.Method;

import gr.uom.java.xmi.LocationInfo;
import gr.uom.java.xmi.UMLAnnotation;
import gr.uom.java.xmi.UMLOperation;

/** The methods and classes, whose declaration is in the same line as one of their annotations, e.g., {@code @Override void run();}. */
class AnnotatedDeclarations {
	private static final String COMMENTS = "//.*|/\\*.*?(\\*/|$)";
	private final Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap;

	AnnotatedDeclarations(Map<CodeElement, AbstractChangeHistory<? extends BaseCodeElement>> programElementMap) {
		this.programElementMap = programElementMap;
	}

	/** Returns the last change of the line, i.e., of the annotation, or of the declaration if the line has a part of it. */
	HistoryInfo<? extends BaseCodeElement> blameReturn(Annotation annotation, int lineNumber, String line) {
		AnnotationTrackerChangeHistory annotationHistory = (AnnotationTrackerChangeHistory) programElementMap.get(annotation);
		HistoryInfo<Annotation> annotationInfo = annotationHistory.blameReturn(annotation, lineNumber);
		HistoryInfo<? extends BaseCodeElement> declarationInfo = blameDeclaration(annotation, lineNumber, line);
		if (declarationInfo != null && (annotationInfo == null || declarationInfo.getCommitTime() > annotationInfo.getCommitTime())) {
			return declarationInfo;
		}
		return annotationInfo;
	}

	private HistoryInfo<? extends BaseCodeElement> blameDeclaration(Annotation annotation, int lineNumber, String line) {
		if (annotation.getOperation().isPresent()) {
			if (annotation.getOperation().get() instanceof UMLOperation && hasDeclaration(annotation.getOperation().get().getAnnotations(), lineNumber, line)) {
				Method method = Method.of(annotation.getOperation().get(), annotation.getVersion());
				MethodTrackerChangeHistory history = (MethodTrackerChangeHistory) programElementMap.get(method);
				return history != null ? history.blameReturn(method, lineNumber) : null;
			}
		}
		else if (annotation.getClazz().isPresent() && hasDeclaration(annotation.getClazz().get().getAnnotations(), lineNumber, line)) {
			Class clazz = Class.of(annotation.getClazz().get(), annotation.getVersion());
			ClassTrackerChangeHistory history = (ClassTrackerChangeHistory) programElementMap.get(clazz);
			return history != null ? history.blameReturn(clazz, lineNumber) : null;
		}
		return null;
	}

	/** Checks if the line has something else than the annotations and comments. */
	private static boolean hasDeclaration(List<UMLAnnotation> annotations, int lineNumber, String line) {
		StringBuilder text = new StringBuilder(line);
		for (UMLAnnotation annotation : annotations) {
			LocationInfo location = annotation.getLocationInfo();
			if (location.getStartLine() > lineNumber || location.getEndLine() < lineNumber) {
				continue;
			}
			if (location.getStartLine() == location.getEndLine() && location.getStartColumn() >= location.getEndColumn()) {
				//the columns are not available for all languages
				return false;
			}
			//the columns are 1-based, except for the first one, which is 0
			int start = location.getStartLine() == lineNumber ? Math.max(location.getStartColumn() - 1, 0) : 0;
			int end = location.getEndLine() == lineNumber ? Math.max(location.getEndColumn() - 1, 0) : line.length();
			for (int i = start; i < end; i++) {
				text.setCharAt(i, ' ');
			}
		}
		return !text.toString().replaceAll(COMMENTS, "").isBlank();
	}
}
