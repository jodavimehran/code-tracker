package org.codetracker.element;

import gr.uom.java.xmi.*;
import gr.uom.java.xmi.LocationInfo.CodeElementType;
import gr.uom.java.xmi.decomposition.AbstractCodeFragment;
import gr.uom.java.xmi.decomposition.AbstractStatement;
import gr.uom.java.xmi.decomposition.CompositeStatementObject;
import gr.uom.java.xmi.decomposition.LambdaExpressionObject;
import gr.uom.java.xmi.decomposition.StatementObject;
import gr.uom.java.xmi.decomposition.VariableDeclaration;

import org.codetracker.api.Version;
import org.codetracker.util.IdentityMemo;
import org.codetracker.util.Util;

import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class Method extends BaseCodeElement {
    private final VariableDeclarationContainer umlOperation;
    private final String documentsHashCode;
    private final String identifierIgnoringVersionAndDocumentationAndBody;
    private final String identifierIgnoringVersionAndAnnotation;

    private Method(VariableDeclarationContainer umlOperation, String identifierIgnoringVersion, String identifierIgnoringVersionAndDocumentationAndBody, String identifierIgnoringVersionAndAnnotation, String name, String filePath, Version version, String documentsHashCode) {
        super(identifierIgnoringVersion, name, filePath, version);
        this.umlOperation = umlOperation;
        this.documentsHashCode = documentsHashCode;
        this.identifierIgnoringVersionAndDocumentationAndBody = identifierIgnoringVersionAndDocumentationAndBody;
        this.identifierIgnoringVersionAndAnnotation = identifierIgnoringVersionAndAnnotation;
    }

    public BaseCodeElement of(Version version) {
    	return of(this.umlOperation, version);
    }

    public static Method of(VariableDeclarationContainer umlOperation, Version version) {
        String[] ids = IdentityMemo.get(umlOperation, Method::computeIdentifiers);
        return new Method(umlOperation, ids[0], ids[1], ids[2], ids[3], umlOperation.getLocationInfo().getFilePath(), version, ids[4]);
    }

    private static String[] computeIdentifiers(VariableDeclarationContainer umlOperation) {
        String sourceFolder = umlOperation.getLocationInfo().getSourceFolder();
        String identifierIgnoringVersion = null;
        String identifierIgnoringVersionAndDocumentationAndBody = null;
        String identifierIgnoringVersionAndAnnotation = null;
        String name = null;
        if (umlOperation instanceof UMLOperation) {
            identifierIgnoringVersion = getIdentifierExcludeVersion((UMLOperation) umlOperation, true, true, true);
            identifierIgnoringVersionAndDocumentationAndBody = getIdentifierExcludeVersion((UMLOperation) umlOperation, false, false, true);
            identifierIgnoringVersionAndAnnotation = getIdentifierExcludeVersion((UMLOperation) umlOperation, true, true, false);
            name = sourceFolder + ((UMLOperation) umlOperation).getKey();
        }
        else if (umlOperation instanceof UMLInitializer) {
            identifierIgnoringVersion = getIdentifierExcludeVersion((UMLInitializer) umlOperation, true, true);
            identifierIgnoringVersionAndDocumentationAndBody = getIdentifierExcludeVersion((UMLInitializer) umlOperation, false, false);
            identifierIgnoringVersionAndAnnotation = identifierIgnoringVersion;
            name = sourceFolder + umlOperation.getName();
        }
        return new String[] {identifierIgnoringVersion, identifierIgnoringVersionAndDocumentationAndBody, identifierIgnoringVersionAndAnnotation, name, getDocumentsSha512(umlOperation)};
    }

    public boolean differInFormatting(Method other) {
    	if (umlOperation instanceof UMLOperation && other.umlOperation instanceof UMLOperation) {
	    	String thisSignature = ((UMLOperation) umlOperation).getActualSignature();
			String otherSignature = ((UMLOperation) other.umlOperation).getActualSignature();
			if (thisSignature != null && otherSignature != null) {
	    		return !thisSignature.equals(otherSignature) && thisSignature.replaceAll("\\s+","").equals(otherSignature.replaceAll("\\s+",""));
	    	}
    	}
    	return false;
    }

	public int signatureStartLine() {
		int methodSignatureStartLine = -1;
		if (umlOperation instanceof UMLOperation) {
			UMLOperation method = (UMLOperation) umlOperation;
			if (method.getModifiers().size() > 0)
				methodSignatureStartLine = method.getModifiers().get(0).getLocationInfo().getStartLine();
			else if (method.getReturnParameter() != null)
				methodSignatureStartLine = method.getReturnParameter().getType().getLocationInfo().getStartLine();
			else if (method.getParameterTypeList().size() > 0)
				methodSignatureStartLine = method.getParameterTypeList().get(0).getLocationInfo().getStartLine();
			else if (method.getThrownExceptionTypes().size() > 0)
				methodSignatureStartLine = method.getThrownExceptionTypes().get(0).getLocationInfo().getStartLine();
		}
		return methodSignatureStartLine;
	}

	/** The text of the signature. Empty for the members of annotation types, because RefactoringMiner does not provide it. */
	public String getActualSignature() {
		String signature = umlOperation instanceof UMLOperation ? ((UMLOperation) umlOperation).getActualSignature() : null;
		return signature != null ? signature : "";
	}

    public boolean isMultiLine() {
    	if (umlOperation.getBody() != null && umlOperation instanceof UMLOperation) {
    		int bodyStartLine = umlOperation.getBody().getCompositeStatement().getLocationInfo().getStartLine();
    		int methodSignatureStartLine = signatureStartLine();
    		if (methodSignatureStartLine != -1)
    			return bodyStartLine > methodSignatureStartLine;
    	}
    	else if (umlOperation.getBody() == null) {
    		return signatureStartLine() != -1 && getActualSignature().contains("\n");
    	}
    	return false;
    }

    public Variable findVariable(Predicate<Variable> equalOperator) {
        for (VariableDeclaration variableDeclaration : umlOperation.getAllVariableDeclarations()) {
            Variable variable = Variable.of(variableDeclaration, this);
            if (equalOperator.test(variable)) {
                return variable;
            }
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
            for (UMLOperation operation : anonymousClass.getOperations()) {
                for (VariableDeclaration variableDeclaration : operation.getAllVariableDeclarations()) {
                    Variable variable = Variable.of(variableDeclaration, this);
                    if (equalOperator.test(variable)) {
                        return variable;
                    }
                }
            }
        }
        for (LambdaExpressionObject lambda : umlOperation.getAllLambdas()) {
            for (VariableDeclaration parameter : lambda.getParameters()) {
                Variable variable = Variable.of(parameter, this);
                if (equalOperator.test(variable)) {
                    return variable;
                }
            }
        }
        return null;
    }

    public Block findBlock(Predicate<Block> equalOperator) {
        if (umlOperation.getBody() != null) {
            for (AbstractStatement composite : umlOperation.getBody().getCompositeStatement().getAllStatements()) {
                Block block = Block.of(composite, this);
                if (block != null && equalOperator.test(block)) {
                    return block;
                }
            }
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
            for (UMLOperation operation : anonymousClass.getOperations()) {
                if (operation.getBody() != null) {
                    for (AbstractStatement composite : operation.getBody().getCompositeStatement().getAllStatements()) {
                        Block block = Block.of(composite, this);
                        if (block != null && equalOperator.test(block)) {
                            return block;
                        }
                    }
                }
            }
        }
        for (LambdaExpressionObject lambda : umlOperation.getAllLambdas()) {
            if (lambda.getBody() != null) {
                for (AbstractStatement composite : lambda.getBody().getCompositeStatement().getAllStatements()) {
                    Block block = Block.of(composite, this);
                    if (block != null && equalOperator.test(block)) {
                        return block;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Indexes the statements of this method by the identifier (ignoring version) of their block, in the same
     * traversal order as {@link #findBlock(Predicate)}. For an identifier, the index holds the statement of the block
     * that {@code findBlock(b -> b.getIdentifierIgnoringVersion().equals(identifier))} would return.
     * It also holds each statement by its identifier and its line in the method body.
     * Use {@link #findBlock(Map, Block)} to look up a block.
     */
    public Map<String, AbstractStatement> blockIndex() {
        Map<String, AbstractStatement> index = new HashMap<>();
        if (umlOperation.getBody() != null) {
            indexBlocks(umlOperation.getBody().getCompositeStatement().getAllStatements(), index);
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
            for (UMLOperation operation : anonymousClass.getOperations()) {
                if (operation.getBody() != null) {
                    indexBlocks(operation.getBody().getCompositeStatement().getAllStatements(), index);
                }
            }
        }
        for (LambdaExpressionObject lambda : umlOperation.getAllLambdas()) {
            if (lambda.getBody() != null) {
                indexBlocks(lambda.getBody().getCompositeStatement().getAllStatements(), index);
            }
        }
        return index;
    }

    private void indexBlocks(List<AbstractStatement> statements, Map<String, AbstractStatement> index) {
        for (AbstractStatement composite : statements) {
            Block block = Block.of(composite, this);
            if (block != null) {
                index.putIfAbsent(block.getIdentifierIgnoringVersion(), composite);
                index.putIfAbsent(positionKey(block), composite);
            }
        }
    }

    /**
     * Equivalent to {@code findBlock(b -> b.getIdentifierIgnoringVersion().equals(identifier))}, using an index
     * built by {@link #blockIndex()} for this method. Returns a new Block, like findBlock.
     */
    public Block findBlock(Map<String, AbstractStatement> blockIndex, String identifier) {
        AbstractStatement statement = blockIndex.get(identifier);
        return statement != null ? Block.of(statement, this) : null;
    }

    /**
     * Finds the statement of this method that is equal to the given one, using an index built by {@link #blockIndex()}.
     * Of several equal statements, it is the one on the same line of the method body, or else the first one.
     */
    public Block findBlock(Map<String, AbstractStatement> blockIndex, Block currentBlock) {
        Block block = findBlock(blockIndex, positionKey(currentBlock));
        return block != null ? block : findBlock(blockIndex, currentBlock.getIdentifierIgnoringVersion());
    }

    /** Equivalent to {@link #findBlock(Map, Block)}, without an index. */
    public Block findBlock(Block currentBlock) {
        Block block = findBlock(b -> positionKey(b).equals(positionKey(currentBlock)));
        return block != null ? block : findBlock(currentBlock::equalIdentifierIgnoringVersion);
    }

    private static String positionKey(Block block) {
        return block.getIdentifierIgnoringVersion() + "@" + block.lineInBody();
    }

    public Block findBlockWithoutName(Predicate<Block> equalOperator) {
        if (umlOperation.getBody() != null) {
        	//first process leaves then composites
            for (AbstractCodeFragment leaf : umlOperation.getBody().getCompositeStatement().getLeaves()) {
            	if (leaf instanceof StatementObject) {
	                Block block = Block.of((StatementObject)leaf, this);
	                if (block != null && equalOperator.test(block)) {
	                	/*if (leaf.getLambdas().size() > 0) {
	                		for (LambdaExpressionObject lambda : leaf.getLambdas()) {
	                			if(lambda.getBody() != null) {
	                				for (AbstractCodeFragment lambdaLeaf : lambda.getBody().getCompositeStatement().getLeaves()) {
	                					if (lambdaLeaf instanceof StatementObject) {
	                						Block lambdaBlock = Block.of((StatementObject)lambdaLeaf, this);
	                						if (lambdaBlock != null && equalOperator.test(lambdaBlock)) {
	                							return lambdaBlock;
	                						}
	                					}
	                				}
	                				for (CompositeStatementObject lambdaComposite : lambda.getBody().getCompositeStatement().getInnerNodes()) {
	                					Block lambdaBlock = Block.of(lambdaComposite, this);
	                					if (lambdaBlock != null && equalOperator.test(lambdaBlock)) {
	                						return lambdaBlock;
	                					}
	                				}
	                			}
	                		}
	                	}*/
	                    return block;
	                }
            	}
            }
            Map<CodeElementType, Block> matches = new LinkedHashMap<CodeElementType, Block>();
            for (CompositeStatementObject composite : umlOperation.getBody().getCompositeStatement().getInnerNodes()) {
                Block block = Block.of(composite, this);
                if (block != null && equalOperator.test(block)) {
                    matches.put(block.getLocation().getCodeElementType(), block);
                }
            }
            Block block = promotionStrategy(matches);
            if (block != null) {
            	return block;
            }
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
            for (UMLOperation operation : anonymousClass.getOperations()) {
                if (operation.getBody() != null) {
                	//first process leaves then composites
                	for (AbstractCodeFragment leaf : operation.getBody().getCompositeStatement().getLeaves()) {
                    	if (leaf instanceof StatementObject) {
        	                Block block = Block.of((StatementObject)leaf, this);
        	                if (block != null && equalOperator.test(block)) {
        	                    return block;
        	                }
                    	}
                    }
                	Map<CodeElementType, Block> matches = new LinkedHashMap<CodeElementType, Block>();
                    for (CompositeStatementObject composite : operation.getBody().getCompositeStatement().getInnerNodes()) {
                        Block block = Block.of(composite, this);
                        if (block != null && equalOperator.test(block)) {
                        	matches.put(block.getLocation().getCodeElementType(), block);
                        }
                    }
                    Block block = promotionStrategy(matches);
                    if (block != null) {
                    	return block;
                    }
                }
            }
        }
        for (LambdaExpressionObject lambda : umlOperation.getAllLambdas()) {
            if (lambda.getBody() != null) {
            	//first process leaves then composites
            	for (AbstractCodeFragment leaf : lambda.getBody().getCompositeStatement().getLeaves()) {
                	if (leaf instanceof StatementObject) {
    	                Block block = Block.of((StatementObject)leaf, this);
    	                if (block != null && equalOperator.test(block)) {
    	                    return block;
    	                }
                	}
                }
            	Map<CodeElementType, Block> matches = new LinkedHashMap<CodeElementType, Block>();
                for (CompositeStatementObject composite : lambda.getBody().getCompositeStatement().getInnerNodes()) {
                    Block block = Block.of(composite, this);
                    if (block != null && equalOperator.test(block)) {
                    	matches.put(block.getLocation().getCodeElementType(), block);
                    }
                }
                Block block = promotionStrategy(matches);
                if (block != null) {
                	return block;
                }
            }
        }
        return null;
    }

	private Block promotionStrategy(Map<CodeElementType, Block> matches) {
		//promote catch over try
		if (matches.containsKey(CodeElementType.CATCH_CLAUSE)) {
			return matches.get(CodeElementType.CATCH_CLAUSE);
		}
		if (matches.containsKey(CodeElementType.FINALLY_BLOCK)) {
			return matches.get(CodeElementType.FINALLY_BLOCK);
		}
		for (CodeElementType key : matches.keySet()) {
			if (!key.equals(CodeElementType.BLOCK)) {
				return matches.get(key);
			}
			else if(matches.size() == 1 && matches.get(key).getComposite().getParent() != null &&
					!matches.get(key).getComposite().getParent().getLocationInfo().getCodeElementType().equals(CodeElementType.IF_STATEMENT)) {
				return matches.get(key);
			}
		}
		return null;
	}

    public Comment findComment(Predicate<Comment> equalOperator) {
        for (UMLComment umlComment : umlOperation.getComments()) {
            Comment comment = Comment.of(umlComment, this);
            if (comment != null && equalOperator.test(comment)) {
                return comment;
            }
        }
        if (umlOperation instanceof UMLOperation) {
        	UMLJavadoc javadoc = ((UMLOperation) umlOperation).getJavadoc();
        	if (javadoc != null) {
        		Comment comment = Comment.of(javadoc, this);
        		if (comment != null && equalOperator.test(comment)) {
                    return comment;
                }
        	}
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
        	for (UMLComment umlComment : anonymousClass.getComments()) {
        		Comment comment = Comment.of(umlComment, this);
                if (comment != null && equalOperator.test(comment)) {
                    return comment;
                }
        	}
            for (UMLOperation operation : anonymousClass.getOperations()) {
                for (UMLComment umlComment : operation.getComments()) {
                    Comment comment = Comment.of(umlComment, this);
                    if (comment != null && equalOperator.test(comment)) {
                        return comment;
                    }
                }
            }
        }
        for (LambdaExpressionObject lambda : umlOperation.getAllLambdas()) {
            for (UMLComment umlComment : lambda.getComments()) {
                Comment comment = Comment.of(umlComment, this);
                if (comment != null && equalOperator.test(comment)) {
                    return comment;
                }
            }
        }
        return null;
    }

    public Annotation findAnnotation(Predicate<Annotation> equalOperator) {
        for (UMLAnnotation umlAnnotation : umlOperation.getAnnotations()) {
        	Annotation annotation = Annotation.of(umlAnnotation, this);
            if (annotation != null && equalOperator.test(annotation)) {
                return annotation;
            }
        }
        for (UMLAnonymousClass anonymousClass : umlOperation.getAnonymousClassList()) {
            for (UMLOperation operation : anonymousClass.getOperations()) {
                for (UMLAnnotation umlAnnotation : operation.getAnnotations()) {
                	Annotation annotation = Annotation.of(umlAnnotation, this);
                    if (annotation != null && equalOperator.test(annotation)) {
                        return annotation;
                    }
                }
            }
        }
        return null;
    }

    public VariableDeclarationContainer getUmlOperation() {
        return umlOperation;
    }

    public boolean equalIdentifierIgnoringVersionAndDocumentAndBody(Method method) {
        return this.identifierIgnoringVersionAndDocumentationAndBody.equals(method.identifierIgnoringVersionAndDocumentationAndBody);
    }

    public boolean equalIdentifierIgnoringVersionAndAnnotation(Method method) {
        return this.identifierIgnoringVersionAndAnnotation.equals(method.identifierIgnoringVersionAndAnnotation);
    }

    public boolean equalDocuments(Method method) {
        if (this.documentsHashCode == null && method.documentsHashCode == null) return true;

        if (this.documentsHashCode == null || method.documentsHashCode == null) {
            return false;
        }
        return this.documentsHashCode.equals(method.documentsHashCode);
    }

    public boolean equalBody(Method method) {
        if (this.umlOperation.getBody() == null && method.umlOperation.getBody() == null) return true;

        if (this.umlOperation.getBody() == null || method.umlOperation.getBody() == null) {
            return false;
        }
        return this.umlOperation.getBody().getBodyHashCode() == method.umlOperation.getBody().getBodyHashCode();
    }

    public static String getIdentifierExcludeVersion(UMLOperation info, boolean containsBody, boolean containsDocumentation, boolean containsAnnotations) {
        StringBuilder sb = new StringBuilder();
        sb.append(info.getLocationInfo().getSourceFolder());
        sb.append(info.getClassName());
        sb.append(String.format("#(%s)", info.getVisibility().toString()));

        List<String> modifiers = new ArrayList<>();
        if (info.isStatic())
            modifiers.add("static");
        if (info.isAbstract())
            modifiers.add("abstract");
        if (info.isFinal())
            modifiers.add("final");

        if (info.isSynchronized())
            modifiers.add("synchronized");

        if (!modifiers.isEmpty()) {
            modifiers.sort(String::compareTo);
            sb.append(String.format("(%s)", String.join(",", modifiers)));
        }

        sb.append(info.getName());
        sb.append("(");
        sb.append(info.getParametersWithoutReturnType().stream().map(Method.MethodParameter::new).map(Objects::toString).collect(Collectors.joining(",")));
        sb.append(")");
        if (info.getReturnParameter() != null) {
            sb.append(":");
            sb.append(info.getReturnParameter());
        }
        if (!info.getThrownExceptionTypes().isEmpty()) {
            sb.append("[");
            sb.append(info.getThrownExceptionTypes().stream().map(Object::toString).collect(Collectors.joining(",")));
            sb.append("]");
        }
        if (containsBody && info.getBody() != null) {
            sb.append("{");
            sb.append(info.getBody().getBodyHashCode());
            sb.append("}");
        }
        if (containsDocumentation && !info.getComments().isEmpty()) {
            sb.append("{");
            sb.append(getDocumentsSha512(info));
            sb.append("}");
        }
        if (containsAnnotations) {
            sb.append(Util.annotationsToString(info.getAnnotations()));
        }
        return sb.toString();
    }

    public static String getIdentifierExcludeVersion(UMLInitializer info, boolean containsBody, boolean containsDocumentation) {
        StringBuilder sb = new StringBuilder();
        sb.append(info.getLocationInfo().getSourceFolder());
        sb.append(info.getClassName());
        sb.append("#");

        List<String> modifiers = new ArrayList<>();
        if (info.isStatic())
            modifiers.add("static");

        if (!modifiers.isEmpty()) {
            modifiers.sort(String::compareTo);
            sb.append(String.format("(%s)", String.join(",", modifiers)));
        }

        sb.append(info.getName());

        if (containsBody && info.getBody() != null) {
            sb.append("{");
            sb.append(info.getBody().getBodyHashCode());
            sb.append("}");
        }
        if (containsDocumentation && !info.getComments().isEmpty()) {
            sb.append("{");
            sb.append(getDocumentsSha512(info));
            sb.append("}");
        }
        return sb.toString();
    }

    public static String getDocumentsSha512(VariableDeclarationContainer info) {
        if (info.getComments().isEmpty())
            return null;
        return Util.getSHA512(info.getComments().stream().map(UMLComment::getFullText).collect(Collectors.joining(";")));
    }

	public void checkClosingBracket(int lineNumber) {
		//the only line of a declaration, or the last line of one without a body, is not a closing bracket
		if (getLocation().getEndLine() == lineNumber && umlOperation.getBody() != null &&
				umlOperation.getBody().getCompositeStatement().getLocationInfo().getStartLine() < lineNumber) {
			setClosingCurlyBracket(true);
		}
	}

    @Override
    public LocationInfo getLocation() {
        return umlOperation.getLocationInfo();
    }

    public static class MethodParameter {
        private final UMLParameter info;
        private final Set<UMLAnnotation> annotations;

        public MethodParameter(UMLParameter info) {
            this.info = info;
            annotations = new HashSet<>(info.getAnnotations());
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            MethodParameter that = (MethodParameter) o;
            return Objects.equals(this.info, that.info) &&
                    Objects.equals(this.info.getVariableDeclaration().isFinal(), that.info.getVariableDeclaration().isFinal()) &&
                    Objects.equals(this.info.getName(), that.info.getName()) &&
                    Objects.equals(this.annotations, that.annotations);
        }

        @Override
        public int hashCode() {
            return Objects.hash(info, info.getName(), annotations, info.getVariableDeclaration().isFinal());
        }

        @Override
        public String toString() {
            return (this.info.getVariableDeclaration().isFinal() ? "(final)" : "") + info.toString().replace(" ", ":") + Util.annotationsToString(info.getAnnotations());
        }

    }
}
