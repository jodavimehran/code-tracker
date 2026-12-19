package org.codetracker.util;

import com.google.common.graph.EndpointPair;
import com.google.common.graph.MutableValueGraph;
import com.google.common.graph.ValueGraphBuilder;
import org.codetracker.GraphImpl;
import org.codetracker.HistoryImpl;
import org.codetracker.api.CodeTracker;
import org.codetracker.api.Edge;
import org.codetracker.api.Graph;
import org.codetracker.api.History;
import org.codetracker.element.Method;
import org.codetracker.experiment.oracle.MethodOracle;
import org.codetracker.experiment.oracle.history.ChangeHistory;
import org.codetracker.experiment.oracle.history.MethodHistoryInfo;
import org.junit.jupiter.params.provider.Arguments;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Forward method tracking on the method oracle: each history with exactly one introduced change is tracked forward,
 * from that change (its commit, file, method name and start line) to the commit where backward tracking starts.
 * The expected changes are the oracle's, and the expected counts are backward's (method/*-expected.txt).
 */
public class MethodForwardOracleTest extends OracleTest {
	private static final String EXPECTED = System.getProperty("user.dir") + "/src/test/resources/method/";

	static ChangeHistory introduced(MethodHistoryInfo info) {
		List<ChangeHistory> introduced = info.getExpectedChanges().stream()
				.filter(change -> change.getChangeType().equals("introduced")).collect(Collectors.toList());
		return introduced.size() == 1 ? introduced.get(0) : null;
	}

	static String methodName(String elementName) {
		String signature = elementName.substring(elementName.lastIndexOf('#') + 1);
		return signature.substring(0, signature.indexOf('('));
	}

	private static History<Method> forwardTracker(MethodHistoryInfo info, String gitURL) throws Exception {
		ChangeHistory start = introduced(info);
		return branch(CodeTracker.methodTracker()
			.gitURL(gitURL)
			.filePath(start.getElementFileAfter())
			.startCommitId(start.getCommitId())
			.endCommitId(info.getStartCommitId())
			.methodName(methodName(start.getElementNameAfter()))
			.methodDeclarationLineNumber(start.getElementStartLineAfter())
			.buildForwardWithLocalFiles()
			.track(), info);
	}

	/**
	 * The branch of a forward history that ends at the oracle's method in the end commit: that node, its ancestors and the edges
	 * between them. A method with several descendants in the end commit gives a tree; backward tracks only one of them.
	 * A history with one node in the end commit is a chain and is kept whole: the links between versions with the same
	 * identity (for example around a type parameter change) do not always form a path of predecessors.
	 */
	public static History<Method> branch(History<Method> history, MethodHistoryInfo info) {
		Graph<Method, Edge> graph = history.getGraph();
		Set<Method> ancestors = new HashSet<>();
		Deque<Method> queue = new ArrayDeque<>();
		long endNodes = graph.getNodeList().stream().filter(node -> node.getVersion().getId().equals(info.getStartCommitId())).count();
		if (endNodes <= 1)
			return history;
		for (Method node : graph.getNodeList()) {
			if (node.getVersion().getId().equals(info.getStartCommitId()) && node.getFilePath().equals(info.getFilePath())
					&& node.getUmlOperation().getName().equals(info.getFunctionName())
					&& node.getUmlOperation().getLocationInfo().getStartLine() <= info.getFunctionStartLine()
					&& node.getUmlOperation().getLocationInfo().getEndLine() >= info.getFunctionStartLine())
				queue.add(node);
		}
		while (!queue.isEmpty()) {
			Method node = queue.poll();
			if (ancestors.add(node))
				queue.addAll(graph.predecessors(node));
		}
		MutableValueGraph<Method, Edge> branch = ValueGraphBuilder.directed().build();
		for (EndpointPair<Method> edge : graph.getEdges())
			if (ancestors.contains(edge.source()) && ancestors.contains(edge.target()))
				branch.putEdgeValue(edge.source(), edge.target(), graph.getEdgeValue(edge).get());
		return new HistoryImpl<>(GraphImpl.of(branch), null);
	}

	public static Stream<Arguments> testProvider() throws IOException {
		Stream.Builder<Arguments> builder = Stream.builder();
		for (MethodOracle oracle : MethodOracle.all()) {
			Map<String, Integer[]> expected = loadExpected(EXPECTED + oracle.getName() + "-expected.txt");
			for (Map.Entry<String, MethodHistoryInfo> history : oracle.getOracle().entrySet()) {
				if (introduced(history.getValue()) == null)
					continue;
				Integer[] counts = expected.getOrDefault(history.getKey(), new Integer[3]);
				builder.add(Arguments.of((CheckedBiFunction<MethodHistoryInfo, String, History<Method>>) MethodForwardOracleTest::forwardTracker,
						history.getValue(), history.getKey(), counts[0], counts[1], counts[2]));
			}
		}
		return builder.build();
	}
}
