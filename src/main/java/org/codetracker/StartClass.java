package org.codetracker;

import java.util.Comparator;

import org.apache.commons.io.FilenameUtils;
import org.codetracker.api.Version;
import org.codetracker.element.Class;

import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLPackageInfo;
import gr.uom.java.xmi.Visibility;

/** The class that the blame of a file follows. */
class StartClass {
	private StartClass() {
	}

	/**
	 * The top-level class with the name of the file, or the first one if no class has this name.
	 * It is taken from the model, because a class can be without a line of its own, such as {@code @Deprecated class A {}}.
	 */
	static Class of(UMLModel umlModel, Version version, String filePath) {
		String fileName = FilenameUtils.getBaseName(filePath);
		UMLClass startClass = umlModel.getClassList().stream()
				.filter(umlClass -> umlClass.isTopLevel() && umlClass.getSourceFile().equals(filePath))
				.min(Comparator.comparing((UMLClass umlClass) -> !umlClass.getNonQualifiedName().equals(fileName))
						.thenComparing(umlClass -> umlClass.getLocationInfo().getStartOffset()))
				.orElseThrow(() -> new IllegalArgumentException("There is no class, interface, enum, record or annotation type in " + filePath + " at commit " + version.getId()));
		return Class.of(startClass, version);
	}

	static boolean isPackageInfo(String filePath) {
		return FilenameUtils.getName(filePath).equals("package-info.java");
	}

	/**
	 * Adds a class for each package-info.java of the model, as the Java compiler does, and returns the model.
	 * The class has the comments, the annotations, the imports and the package declaration of the file.
	 */
	static UMLModel withPackageInfo(UMLModel umlModel) {
		for (UMLPackageInfo packageInfo : umlModel.getPackageInfoList()) {
			UMLClass umlClass = new UMLClass(packageInfo.getPackageName(), "package-info", packageInfo.getLocationInfo(), true, packageInfo.getImportedTypes());
			umlClass.setVisibility(Visibility.PACKAGE);
			umlClass.setPackageDeclaration(packageInfo.getUmlPackage());
			umlClass.setPackageDeclarationJavadoc(packageInfo.getPackageDoc());
			umlClass.getPackageDeclarationComments().addAll(packageInfo.getComments());
			packageInfo.getAnnotations().forEach(umlClass::addAnnotation);
			umlModel.addClass(umlClass);
		}
		return umlModel;
	}
}
