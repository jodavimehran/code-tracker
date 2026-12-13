package org.codetracker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.codetracker.api.History.HistoryInfo;
import org.codetracker.element.BaseCodeElement;

public abstract class AbstractChangeHistory<T extends BaseCodeElement> {
	protected final ArrayDeque<T> elements = new ArrayDeque<>();
	private T start;
	private T current;
	private boolean releaseElementsAfterPoll;
	private final List<T> unreleased = new ArrayList<>();
	public abstract ChangeHistory<T> get();
	
	public List<HistoryInfo<T>> getHistory() {
		List<HistoryInfo<T>> history = HistoryImpl.processHistory(get().getCompleteGraph());
        Collections.reverse(history);
        return history;
	}

	public T getStart() {
		return start;
	}

	public void setStart(T start) {
		this.start = start;
	}

	public T getCurrent() {
		return current;
	}

	public void setCurrent(T current) {
		this.current = current;
	}

	public void addFirst(T element) {
		elements.addFirst(element);
	}

	public void add(T element) {
		elements.add(element);
	}

	public boolean isEmpty() {
		return elements.isEmpty();
	}

	/**
	 * Lets the nodes of this history release their references to the parsed model once tracking has moved past them.
	 * At every poll, the nodes inserted into the graph so far are released, except the start and current elements,
	 * the queued elements and the element the poll returns, which are kept until a later poll.
	 */
	public void releaseElementsAfterPoll() {
		releaseElementsAfterPoll = true;
		get().recordInsertedNodes();
	}

	public T poll() {
		T next = elements.poll();
		if (releaseElementsAfterPoll) {
			unreleased.addAll(get().drainInsertedNodes());
			unreleased.removeIf(element -> {
				if (element == next || element == start || element == current || isQueued(element))
					return false;
				element.release();
				return true;
			});
		}
		return next;
	}

	private boolean isQueued(T element) {
		for (T queued : elements)
			if (queued == element)
				return true;
		return false;
	}

	public T peek() {
		return elements.peek();
	}
}
