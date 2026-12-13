package org.codetracker.element;

import org.codetracker.api.CodeElement;
import org.codetracker.api.Version;

import java.util.Objects;
import java.util.TreeSet;

public abstract class BaseCodeElement implements CodeElement {
    protected final String identifier;
    protected final String identifierIgnoringVersion;
    protected final String name;
    protected final String filePath;
    protected final Version version;
    protected boolean isRemoved;
    protected boolean isAdded;
    protected boolean isStart;
    private boolean closingCurlyBracket;
    private boolean elseBlockStart;
    private boolean elseBlockEnd;
    private boolean doWhileConditional;
    private boolean anonymousClosingBracket;
    private boolean lambdaClosingBracket;
    private boolean released;

    public BaseCodeElement(String identifierIgnoringVersion, String name, String filePath, Version version) {
        this.identifier = version != null ? identifierIgnoringVersion + version : identifierIgnoringVersion;
        this.identifierIgnoringVersion = identifierIgnoringVersion;
        this.name = name;
        this.filePath = filePath;
        this.version = version;
    }

    public abstract BaseCodeElement of(Version anotherVersion);

    /**
     * Drops references that keep a whole parsed model alive, once the tracker no longer needs them.
     * Identity, name, file path, version and location stay available. By default there is nothing to drop.
     */
    public void release() {
        released = true;
    }

    /** Returns a reference that {@link #release()} drops, or fails if it was already dropped. */
    protected <V> V requireNotReleased(V reference) {
        if (released)
            throw new IllegalStateException("the parsed model of " + this + " was released after tracking moved past it");
        return reference;
    }

    public boolean isDoWhileConditional() {
		return doWhileConditional;
	}

	public void setDoWhileConditional(boolean doWhileConditional) {
		this.doWhileConditional = doWhileConditional;
	}

	public boolean isClosingCurlyBracket() {
    	return closingCurlyBracket;
    }

    public void setClosingCurlyBracket(boolean closingCurlyBracket) {
    	this.closingCurlyBracket = closingCurlyBracket;
    }

    public boolean isElseBlockStart() {
		return elseBlockStart;
	}

	public void setElseBlockStart(boolean elseBlockStart) {
		this.elseBlockStart = elseBlockStart;
	}

	public boolean isElseBlockEnd() {
		return elseBlockEnd;
	}

	public void setElseBlockEnd(boolean elseBlockEnd) {
		this.elseBlockEnd = elseBlockEnd;
	}

	public boolean isAnonymousClosingBracket() {
		return anonymousClosingBracket;
	}

	public void setAnonymousClosingBracket(boolean anonymousClosingBracket) {
		this.anonymousClosingBracket = anonymousClosingBracket;
	}

	public boolean isLambdaClosingBracket() {
		return lambdaClosingBracket;
	}

	public void setLambdaClosingBracket(boolean lambdaClosingBracket) {
		this.lambdaClosingBracket = lambdaClosingBracket;
	}

	@Override
    public final int compareTo(CodeElement o) {
        return this.name.compareTo(o.getName());
    }

    @Override
    public final Version getVersion() {
        return version;
    }

    @Override
    public String getFilePath() {
        return filePath;
    }

    public final boolean isRemoved() {
        return isRemoved;
    }

    public final void setRemoved(boolean removed) {
        isRemoved = removed;
    }

    public final boolean isAdded() {
        return isAdded;
    }

    public final void setAdded(boolean added) {
        isAdded = added;
    }

    public boolean isStart() {
        return isStart;
    }

    public void setStart(boolean start) {
        isStart = start;
    }

    @Override
    public String getName() {
        return name;
    }

    public boolean equalIdentifierIgnoringVersion(BaseCodeElement codeElement) {
        return this.identifierIgnoringVersion.equals(codeElement.identifierIgnoringVersion);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        BaseCodeElement that = (BaseCodeElement) o;
        return Objects.equals(identifier, that.identifier);
    }

    @Override
    public int hashCode() {
        return Objects.hash(identifier);
    }

    @Override
    public String toString() {
        if (version != null)
            return String.format("%s%s", name, version);
        return name;
    }

    public String getIdentifier() {
        return identifier;
    }

    public String getIdentifierIgnoringVersion() {
        return identifierIgnoringVersion;
    }

    public static class ModifiersBuilder {
        private final TreeSet<String> modifiers = new TreeSet<>();

        public ModifiersBuilder isFinal(boolean isFinal) {
            if (isFinal)
                modifiers.add("final");
            return this;
        }

        public ModifiersBuilder isStatic(boolean isStatic) {
            if (isStatic)
                modifiers.add("static");
            return this;
        }

        public ModifiersBuilder isTransient(boolean isTransient) {
            if (isTransient)
                modifiers.add("transient");
            return this;
        }

        public ModifiersBuilder isVolatile(boolean isVolatile) {
            if (isVolatile)
                modifiers.add("volatile");
            return this;
        }

        public ModifiersBuilder isAbstract(boolean isAbstract) {
            if (isAbstract)
                modifiers.add("abstract");
            return this;
        }


        public String build(){
            return modifiers.isEmpty() ? "" : "(" + String.join(",", modifiers) + ")";
        }
    }
}
