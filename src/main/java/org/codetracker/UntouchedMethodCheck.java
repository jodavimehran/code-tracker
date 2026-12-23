package org.codetracker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.diff.RawTextComparator;
import org.codetracker.element.Attribute;
import org.codetracker.element.Method;
import org.codetracker.util.GraftRevWalk;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.TreeWalk;

import gr.uom.java.xmi.UMLAnnotation;
import gr.uom.java.xmi.UMLAttribute;
import gr.uom.java.xmi.UMLClass;
import gr.uom.java.xmi.UMLComment;
import gr.uom.java.xmi.UMLEnumConstant;
import gr.uom.java.xmi.UMLModel;
import gr.uom.java.xmi.UMLOperation;
import gr.uom.java.xmi.UMLPackage;

/**
 * Tells, from the diff of a file alone, that a commit leaves a method (or an attribute, in backward tracking) unchanged,
 * so that backward and forward tracking can skip the commit without parsing it. A tracker keeps one check: consecutive
 * commits share a version of the file, and the methods followed in a file need the diff of the same two versions, so the
 * last versions and diffs are kept.
 */
final class UntouchedMethodCheck {
    /** A declaration of a namespace, not the word alone, which comments of C headers have; a comment line that starts with the word also counts. */
    private static final Pattern NAMESPACE = Pattern.compile("(?m)(?:^|[;{}\"])[ \\t]*(?:inline\\s+)?namespace\\b|\\bnamespace\\b[^;{}()]*\\{");

    private final Map<ObjectId, String> contents = new Recent<>();
    private final Map<String, Text> texts = new Recent<>();
    private final Map<List<String>, EditList> diffs = new Recent<>();

    /** The last entries used. */
    private static final class Recent<K, V> extends LinkedHashMap<K, V> {
        private static final int SIZE = 8;

        private Recent() {
            super(2 * SIZE, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > SIZE;
        }
    }

    /** A version of a file, as the diff reads it. */
    private static final class Text {
        private final RawText lines;
        private final boolean hasLoneCarriageReturn;
        private Boolean hasNamespace;

        private Text(String content) {
            this.lines = new RawText(content.getBytes(StandardCharsets.UTF_8));
            this.hasLoneCarriageReturn = findLoneCarriageReturn(content);
        }
    }

    /** Lines {@code start} to {@code end} of a version of a file, counted from 1, both included. */
    static final class Lines {
        final int start;
        final int end;

        Lines(int start, int end) {
            this.start = start;
            this.end = end;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Lines && ((Lines) o).start == start && ((Lines) o).end == end;
        }

        @Override
        public int hashCode() {
            return Objects.hash(start, end);
        }

        @Override
        public String toString() {
            return start + "-" + end;
        }
    }

    /** The content of a version of the file of the tracked method or attribute, and its lines in it. */
    static final class Carried {
        final String content;
        final List<Lines> lines;
        /** Whether the file is a C/C++ header, in which a namespace can change the identity of a function without touching its lines. */
        private final boolean header;
        /** The name of a global variable of C, which another definition can also have, i.e., under an #ifdef; null otherwise. */
        private final String globalVariable;

        Carried(String content, List<Lines> lines) {
            this(content, lines, false, null);
        }

        private Carried(String content, List<Lines> lines, boolean header, String globalVariable) {
            this.content = content;
            this.lines = lines;
            this.header = header;
            this.globalVariable = globalVariable;
        }
    }

    /**
     * What backward tracking carries to the commits after a step that parsed the method's file in {@code model}, with
     * {@code content} as its content: null if no commit may be skipped for {@code method} (see {@link #linesOf}), also when
     * its file is a header with a namespace.
     */
    static Carried carry(Method method, UMLModel model, String content) {
        return content == null ? null : carry(linesOf(method, model), content, isHeader(method.getFilePath()), null);
    }

    /** The same for an attribute (see {@link #linesOf(Attribute, UMLModel)}). */
    static Carried carry(Attribute attribute, UMLModel model, String content) {
        String globalVariable = isJava(attribute.getFilePath()) ? null : attribute.getUmlAttribute().getName();
        return content == null ? null : carry(linesOf(attribute, model), content, isHeader(attribute.getFilePath()), globalVariable);
    }

    private static Carried carry(List<Lines> lines, String content, boolean header, String globalVariable) {
        return lines == null || (header && NAMESPACE.matcher(content).find()) ? null : new Carried(content, lines, header, globalVariable);
    }

    /**
     * What backward tracking carries after a step that goes on: the method's lines in the parent the step read (after a
     * NO CHANGE or a body or documentation change, which do not diff the models), the same as before when the method is
     * not in the commit or comes from a non-first parent, and nothing otherwise. {@code leftModel} and {@code leftContent}
     * are the parent's model and file content that the step read.
     */
    static Carried carryAfter(MethodBackwardStep step, String filePath, Carried carried, UMLModel leftModel, String leftContent) {
        switch (step.getKind()) {
            case NO_CHANGE:
            case BODY_OR_DOCUMENTATION_CHANGE:
                Method leftMethod = step.getLeftMethods().size() == 1 ? step.getLeftMethods().iterator().next() : null;
                if (leftMethod == null || leftModel == null || !leftMethod.getFilePath().equals(filePath))
                    return null;
                return carry(leftMethod, leftModel, leftContent);
            case ABSENT:
            case IN_NON_FIRST_PARENT:
                return carried;
            default:
                return null;
        }
    }

    /** The content of {@code filePath} in {@code commitId}, read as RefactoringMiner reads it, or null if the commit has no such file. */
    String content(Repository repository, String commitId, String filePath) throws IOException {
        try (RevWalk walk = new GraftRevWalk(repository)) {
            RevCommit commit = walk.parseCommit(repository.resolve(commitId));
            try (TreeWalk treeWalk = TreeWalk.forPath(repository, filePath, commit.getTree())) {
                if (treeWalk == null)
                    return null;
                ObjectId id = treeWalk.getObjectId(0);
                String content = contents.get(id);
                if (content == null) {
                    content = new String(repository.open(id).getBytes(), StandardCharsets.UTF_8);
                    contents.put(id, content);
                }
                return content;
            }
        }
    }

    /**
     * Whether backward tracking may skip a commit, recording it as a NO CHANGE without parsing: the commit's version
     * has the method's carried lines (the diff from the commit's content to the carried content leaves them alone), and
     * the diff from the commit's first parent to the commit leaves them alone too. For a global variable of C, neither
     * diff may have its name in a changed line, which could be another definition of it. Returns what to carry to the next
     * commit (the parent's content and the method's lines in it), or null if the commit must be parsed.
     */
    Carried skip(Carried carried, String commitContent, String parentContent) {
        if (carried == null || commitContent == null || parentContent == null || (carried.header && (hasNamespace(commitContent) || hasNamespace(parentContent))))
            return null;
        if (carried.globalVariable != null && (changesName(commitContent, carried.content, carried.globalVariable) || changesName(parentContent, commitContent, carried.globalVariable)))
            return null;
        List<Lines> inCommit = carried.content.equals(commitContent) ? carried.lines : linesInOlder(commitContent, carried.content, carried.lines);
        if (inCommit == null)
            return null;
        List<Lines> inParent = linesInOlder(parentContent, commitContent, inCommit);
        return inParent == null ? null : new Carried(parentContent, inParent, carried.header, carried.globalVariable);
    }

    /**
     * Whether forward tracking may skip a commit, keeping the method as it is without parsing: the parent's version has
     * the method's carried lines, and the diff from the parent to the commit leaves them alone, both checked with
     * {@link #linesInNewer}. Returns what to carry to the next commit (the commit's content and the method's lines in it),
     * or null if the commit must be parsed.
     */
    Carried skipForward(Carried carried, String parentContent, String commitContent) {
        if (carried == null || commitContent == null || parentContent == null || (carried.header && (hasNamespace(commitContent) || hasNamespace(parentContent))))
            return null;
        List<Lines> inParent = carried.content.equals(parentContent) ? carried.lines : linesInNewer(carried.content, parentContent, carried.lines);
        if (inParent == null)
            return null;
        List<Lines> inCommit = linesInNewer(parentContent, commitContent, inParent);
        return inCommit == null ? null : new Carried(commitContent, inCommit, carried.header, carried.globalVariable);
    }

    /**
     * Whether the diff from {@code older} to {@code newer} inserts or changes a line that has one of {@code names} as a
     * word: a commit that adds a method back (such as a revert) writes its name in its declaration. Also true for a text
     * with a lone carriage return, whose lines the diff does not count as the parsers do.
     */
    boolean writesName(String older, String newer, Set<String> names) {
        if (hasLoneCarriageReturn(older) || hasLoneCarriageReturn(newer))
            return true;
        if (names.isEmpty() || older.equals(newer))
            return false;
        String[] newerLines = newer.split("\n", -1);
        for (Edit edit : diff(older, newer)) {
            for (int line = edit.getBeginB(); line < edit.getEndB(); line++) {
                for (String name : names) {
                    for (int at = newerLines[line].indexOf(name); at >= 0; at = newerLines[line].indexOf(name, at + 1)) {
                        int end = at + name.length();
                        if ((at == 0 || !Character.isJavaIdentifierPart(newerLines[line].charAt(at - 1)))
                                && (end == newerLines[line].length() || !Character.isJavaIdentifierPart(newerLines[line].charAt(end))))
                            return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether a line that the diff of the two versions inserts, removes or changes has {@code name} as a word. */
    private boolean changesName(String older, String newer, String name) {
        Set<String> names = Set.of(name);
        return writesName(older, newer, names) || writesName(newer, older, names);
    }

    /**
     * The lines of {@code olderLines} in {@code newer}, or null if the diff touches them seen from either version: the
     * lines found in {@code newer} must also leave {@link #linesInOlder} untouched from {@code newer} back to {@code older}.
     * The second check catches a removal right next to the method, which seen from the older version alone is an insertion
     * outside its lines (junit4 a6368e40: a removed method leaves its annotation on the next method).
     */
    List<Lines> linesInNewer(String older, String newer, List<Lines> olderLines) {
        List<Lines> newerLines = linesInOlder(newer, older, olderLines);
        return newerLines == null || linesInOlder(older, newer, newerLines) == null ? null : newerLines;
    }

    /**
     * The lines of {@code newerLines} in {@code older}, or null if the diff from {@code older} to {@code newer} touches
     * any of them: an edit changes or inserts one of the lines, or removes lines between two of them, right before the
     * first or right after the last of them (lines that the older version had there, such as an annotation or a comment
     * of the method). Also null for no lines, and for a text with a lone carriage return, which the parsers count as the
     * end of a line and the diff does not.
     */
    List<Lines> linesInOlder(String older, String newer, List<Lines> newerLines) {
        if (newerLines.isEmpty() || hasLoneCarriageReturn(older) || hasLoneCarriageReturn(newer))
            return null;
        EditList edits = older.equals(newer) ? new EditList() : diff(older, newer);
        List<Lines> olderLines = new ArrayList<>(newerLines.size());
        for (Lines lines : newerLines) {
            //edits count lines from 0, and their ends are excluded
            int from = lines.start - 1, to = lines.end;
            int shift = 0;
            for (Edit edit : edits) {
                if (edit.getBeginB() < edit.getEndB() ? edit.getBeginB() < to && edit.getEndB() > from : edit.getBeginB() >= from && edit.getBeginB() <= to)
                    return null;
                if (edit.getEndB() <= from)
                    shift += edit.getLengthA() - edit.getLengthB();
            }
            olderLines.add(new Lines(lines.start + shift, lines.end + shift));
        }
        return olderLines;
    }

    /**
     * The lines that the identity of {@code method} depends on, in the version of {@code model}: the method's lines,
     * with its comments and javadoc, the package declaration and, for each class that encloses the method, its lines
     * before its first member. Null when no commit may be skipped for the method: a method without a body (its parse
     * may not locate it whole, RefactoringMiner #1273), a method of an anonymous class, a method of a class in a header,
     * and a file in a language other than Java and C, whose identities may depend on lines that this check does not know
     * (such as namespaces). The functions of a header are followed like those of a C file.
     */
    static List<Lines> linesOf(Method method, UMLModel model) {
        if (!(method.getUmlOperation() instanceof UMLOperation))
            return null;
        UMLOperation operation = (UMLOperation) method.getUmlOperation();
        String filePath = operation.getLocationInfo().getFilePath();
        boolean header = isHeader(filePath);
        if (!(isJava(filePath) || filePath.endsWith(".c") || header) || operation.getBody() == null)
            return null;
        UMLClass owner = null;
        for (UMLClass clazz : model.getClassList())
            if (clazz.getOperations().contains(operation))
                owner = clazz;
        if (owner == null || (header && !owner.isModule()))
            return null;
        List<Lines> lines = new ArrayList<>();
        lines.add(new Lines(firstLine(operation), operation.getLocationInfo().getEndLine()));
        addContainers(lines, owner, filePath, model);
        return lines;
    }

    /**
     * The lines that the identity and the initializer of an attribute (or an enum constant) depend on, in the version of
     * {@code model}: from the end of the previous member of its class to the end of the attribute, since RefactoringMiner
     * locates only the name and the initializer of an attribute, and its modifiers, type, annotations and comments may be
     * in lines above, also shared with other attributes, i.e., int a = 1, b = 2; and the package declaration and the
     * declarations of its classes, as for a method. Null when no commit may be skipped for the attribute: an attribute of
     * an anonymous class, a member of a struct, union, enum or class in C and headers, a global variable that the file
     * defines more than once, and a file in a language other than Java and C.
     */
    static List<Lines> linesOf(Attribute attribute, UMLModel model) {
        UMLAttribute umlAttribute = attribute.getUmlAttribute();
        String filePath = attribute.getFilePath();
        boolean java = isJava(filePath);
        if (!(java || filePath.endsWith(".c") || isHeader(filePath)))
            return null;
        UMLClass owner = null;
        int definitions = 0;
        for (UMLClass clazz : model.getClassList()) {
            for (UMLAttribute other : attributes(clazz)) {
                //two definitions of a global variable may differ in their types and modifiers
                if (other.getName().equals(umlAttribute.getName()) && (java ? Attribute.of(other, attribute.getVersion()).equalIdentifierIgnoringVersion(attribute) : clazz.isModule())) {
                    owner = clazz;
                    definitions++;
                }
            }
        }
        if (definitions != 1 || !attributes(owner).contains(umlAttribute))
            return null;
        int start = firstLine(umlAttribute);
        if (umlAttribute.getType() != null && umlAttribute.getType().getLocationInfo() != null)
            start = Math.min(start, umlAttribute.getType().getLocationInfo().getStartLine());
        for (UMLAnnotation annotation : umlAttribute.getAnnotations())
            start = Math.min(start, annotation.getLocationInfo().getStartLine());
        for (UMLComment comment : umlAttribute.getComments())
            start = Math.min(start, comment.getLocationInfo().getStartLine());
        List<Lines> lines = new ArrayList<>();
        lines.add(new Lines(Math.min(start, endOfPreviousMember(owner, start, model) + 1), umlAttribute.getLocationInfo().getEndLine()));
        addContainers(lines, owner, filePath, model);
        return lines;
    }

    private static List<UMLAttribute> attributes(UMLClass clazz) {
        List<UMLAttribute> attributes = new ArrayList<>(clazz.getAttributes());
        attributes.addAll(clazz.getEnumConstants());
        return attributes;
    }

    /** The last line of the last member of a class that ends before {@code line}, or the line before the class if there is none. */
    private static int endOfPreviousMember(UMLClass clazz, int line, UMLModel model) {
        List<Integer> ends = new ArrayList<>();
        for (UMLOperation operation : clazz.getOperations())
            ends.add(operation.getLocationInfo().getEndLine());
        for (UMLAttribute attribute : attributes(clazz))
            ends.add(attribute.getLocationInfo().getEndLine());
        for (UMLClass inner : model.getClassList())
            if (isInside(inner, clazz))
                ends.add(inner.getLocationInfo().getEndLine());
        int previous = clazz.isModule() ? 0 : clazz.getLocationInfo().getStartLine() - 1;
        for (int end : ends)
            if (end < line)
                previous = Math.max(previous, end);
        return previous;
    }

    /** Adds the lines of the package declaration and of the declarations of {@code owner} and of the classes that enclose it. */
    private static void addContainers(List<Lines> lines, UMLClass owner, String filePath, UMLModel model) {
        for (UMLClass clazz : model.getClassList()) {
            if (!clazz.getLocationInfo().getFilePath().equals(filePath) || !(clazz == owner || owner.getName().startsWith(clazz.getName() + ".")))
                continue;
            //an inner class has no package declaration of its own: its top-level class has it
            Optional<UMLPackage> packageDeclaration = clazz.getPackageDeclaration();
            if (packageDeclaration.isPresent()) {
                Lines declaration = new Lines(packageDeclaration.get().getLocationInfo().getStartLine(), packageDeclaration.get().getLocationInfo().getEndLine());
                if (!lines.contains(declaration))
                    lines.add(declaration);
            }
            if (!clazz.isModule())
                lines.add(declaration(clazz, model));
        }
    }

    private static boolean isInside(UMLClass inner, UMLClass clazz) {
        return inner.getName().startsWith(clazz.getName() + ".") && inner.getLocationInfo().getFilePath().equals(clazz.getLocationInfo().getFilePath());
    }

    private static boolean isJava(String filePath) {
        return filePath.endsWith(".java");
    }

    private static boolean isHeader(String filePath) {
        return filePath.endsWith(".h");
    }

    private static int firstLine(UMLOperation operation) {
        int start = operation.getLocationInfo().getStartLine();
        for (UMLComment comment : operation.getComments())
            start = Math.min(start, comment.getLocationInfo().getStartLine());
        if (operation.getJavadoc() != null)
            start = Math.min(start, operation.getJavadoc().getLocationInfo().getStartLine());
        return start;
    }

    /** The lines of a class before its first member (operation, attribute, enum constant or inner class); the whole class if it has none. */
    private static Lines declaration(UMLClass clazz, UMLModel model) {
        int start = clazz.getLocationInfo().getStartLine();
        int firstMember = clazz.getLocationInfo().getEndLine() + 1;
        for (UMLOperation operation : clazz.getOperations())
            firstMember = Math.min(firstMember, firstLine(operation));
        for (UMLAttribute attribute : clazz.getAttributes())
            firstMember = Math.min(firstMember, firstLine(attribute));
        for (UMLEnumConstant constant : clazz.getEnumConstants())
            firstMember = Math.min(firstMember, firstLine(constant));
        for (UMLClass inner : model.getClassList())
            if (isInside(inner, clazz))
                firstMember = Math.min(firstMember, inner.getLocationInfo().getStartLine());
        return new Lines(start, Math.max(start, firstMember - 1));
    }

    private static int firstLine(UMLAttribute attribute) {
        int start = attribute.getLocationInfo().getStartLine();
        if (attribute.getJavadoc() != null)
            start = Math.min(start, attribute.getJavadoc().getLocationInfo().getStartLine());
        return start;
    }

    private Text text(String content) {
        return texts.computeIfAbsent(content, Text::new);
    }

    private boolean hasLoneCarriageReturn(String content) {
        return text(content).hasLoneCarriageReturn;
    }

    private boolean hasNamespace(String content) {
        Text text = text(content);
        if (text.hasNamespace == null)
            text.hasNamespace = NAMESPACE.matcher(content).find();
        return text.hasNamespace;
    }

    private static boolean findLoneCarriageReturn(String text) {
        for (int i = text.indexOf('\r'); i >= 0; i = text.indexOf('\r', i + 1))
            if (i + 1 == text.length() || text.charAt(i + 1) != '\n')
                return true;
        return false;
    }

    EditList diff(String older, String newer) {
        return diffs.computeIfAbsent(List.of(older, newer), versions -> DiffAlgorithm.getAlgorithm(DiffAlgorithm.SupportedAlgorithm.MYERS)
                .diff(RawTextComparator.DEFAULT, text(older).lines, text(newer).lines));
    }
}
