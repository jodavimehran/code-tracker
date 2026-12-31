package org.codetracker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.codetracker.api.History;
import org.codetracker.element.BaseCodeElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import gr.uom.java.xmi.LocationInfo.CodeElementType;

/** The lines of new and moved statements, and of their methods and classes, are credited to a commit. */
public class AddedStatementBlameTest {
	private static final String PATH = "src/p/A.java";

	@TempDir
	Path dir;
	private MethodTrackerSkipTest.TestRepository r;

	@BeforeEach
	public void create() throws Exception {
		r = new MethodTrackerSkipTest.TestRepository(dir);
	}

	@AfterEach
	public void close() {
		r.close();
	}

	/**
	 * Commits the versions of the class body, the first one as commit 0, and checks the last one. Each of its lines starts
	 * with the number of the commit that it is credited to, or with ? if it is not checked. A version is null, if the file does
	 * not exist yet.
	 */
	private void assertBlame(String expected, String... versions) throws Exception {
		List<String> commits = new ArrayList<>();
		for (int i = 0; i < versions.length; i++)
			commits.add(versions[i] == null ? r.commit("src/p/B.java", "class B {\n}\n", "commit " + i) :
					r.commit(PATH, "class A {\n" + versions[i] + "}\n", "commit " + i));
		commits.add(r.commit(PATH, "class A {\n" + expected.replaceAll("(?m)^[\\d?] ", "") + "}\n", "commit " + versions.length));
		FileTrackerImpl tracker = new FileTrackerImpl(r.git.getRepository(), commits.get(versions.length), PATH);
		tracker.blame();
		StringBuilder blame = new StringBuilder();
		String[] lines = expected.split("\n");
		for (int i = 0; i < lines.length; i++) {
			History.HistoryInfo<? extends BaseCodeElement> info = tracker.getBlameInfo().get(2 + i);
			blame.append(lines[i].startsWith("?") ? "?" : info == null ? "-" : commits.indexOf(info.getCommitId())).append(lines[i].substring(1)).append('\n');
		}
		assertEquals(expected, blame.toString());
	}

	@Test
	public void statementsMovedIntoTheAnonymousClassOfANewStatement() throws Exception {
		assertBlame(
				"0 	void open(java.util.List<String> list) {\n" +
				"2 		executor.execute(() -> {\n" +
				"1 			try {\n" +
				"1 				logger.info(\"Connecting to \" + getUri());\n" +
				"1 				Object target = (endpoint != null) ? endpoint : provider.getHandler();\n" +
				"1 				session = container.connect(target, getUri());\n" +
				"? 			}\n" +
				"1 			catch (Throwable ex) {\n" +
				"1 				logger.error(\"Failed to connect\", ex);\n" +
				"1 			}\n" +
				"1 		});\n" +
				"0 	}\n",
				"	void open(java.util.List<String> list) {\n" +
				"		Object endpoint = (this.endpoint != null) ? this.endpoint : this.provider.getHandler();\n" +
				"		this.session = this.container.connect(endpoint, getUri());\n" +
				"	}\n",
				"	void open(java.util.List<String> list) {\n" +
				"		executor.execute(new Runnable() {\n" +
				"			@Override\n" +
				"			public void run() {\n" +
				"				try {\n" +
				"					logger.info(\"Connecting to \" + getUri());\n" +
				"					Object target = (endpoint != null) ? endpoint : provider.getHandler();\n" +
				"					session = container.connect(target, getUri());\n" +
				"				}\n" +
				"				catch (Throwable ex) {\n" +
				"					logger.error(\"Failed to connect\", ex);\n" +
				"				}\n" +
				"			}\n" +
				"		});\n" +
				"	}\n");
	}

	@Test
	public void extractedVariable() throws Exception {
		assertBlame(
				"0 	public boolean equals(Object other) {\n" +
				"1 		if (this == other) {\n" +
				"1 			return true;\n" +
				"1 		}\n" +
				"1 		if (!(other instanceof A)) {\n" +
				"1 			return false;\n" +
				"1 		}\n" +
				"1 		A otherA = (A) other;\n" +
				"1 		return name.equals(otherA.name) && size == otherA.size;\n" +
				"0 	}\n",
				"	public boolean equals(Object other) {\n" +
				"		return (other instanceof A && name.equals(((A) other).name));\n" +
				"	}\n");
	}

	@Test
	public void conditionOfANewDoWhileLoop() throws Exception {
		assertBlame(
				"0 	void m(java.util.Iterator<String> i) {\n" +
				"0 		System.out.println(\"m\");\n" +
				"1 		do {\n" +
				"1 			System.out.println(i.next());\n" +
				"1 		}\n" +
				"1 		while (i.hasNext());\n" +
				"0 	}\n",
				"	void m(java.util.Iterator<String> i) {\n" +
				"		System.out.println(\"m\");\n" +
				"	}\n");
	}

	@Test
	public void changedConditionOfADoWhileLoop() throws Exception {
		assertBlame(
				"0 	void m(java.util.Iterator<String> i) {\n" +
				"0 		System.out.println(\"m\");\n" +
				"0 		do {\n" +
				"0 			System.out.println(i.next());\n" +
				"0 		}\n" +
				"1 		while (i.hasNext() && i != null);\n" +
				"0 	}\n",
				"	void m(java.util.Iterator<String> i) {\n" +
				"		System.out.println(\"m\");\n" +
				"		do {\n" +
				"			System.out.println(i.next());\n" +
				"		}\n" +
				"		while (i.hasNext());\n" +
				"	}\n");
	}

	/** RefactoringMiner reports that the assignment in the setter became an assignment in the other method. */
	@Test
	public void blocksOfAMethodThatIsAlsoMatchedWithAMethodAddedLater() throws Exception {
		assertBlame(
				"2 	void process(Object result, Request request) {\n" +
				"0 		logger.info(\"processing the request\");\n" +
				"0 		if (request.isEmpty()) {\n" +
				"0 			request.prepare(\"first\");\n" +
				"0 		}\n" +
				"2 		result = request.result();\n" +
				"0 		request.connect(8080);\n" +
				"? 	}\n",
				"	void process(Object result, Request request) throws Exception {\n" +
				"		logger.info(\"processing the request\");\n" +
				"		if (request.isEmpty()) {\n" +
				"			request.prepare(\"first\");\n" +
				"		}\n" +
				"		setHandler(result);\n" +
				"		request.connect(8080);\n" +
				"	}\n",
				"	void process(Object result, Request request) throws Exception {\n" +
				"		logger.info(\"processing the request\");\n" +
				"		if (request.isEmpty()) {\n" +
				"			request.prepare(\"first\");\n" +
				"		}\n" +
				"		setHandler(result);\n" +
				"		request.connect(8080);\n" +
				"	}\n" +
				"\n" +
				"	private Object handler;\n" +
				"\n" +
				"	void setHandler(Object handler) {\n" +
				"		this.handler = handler;\n" +
				"	}\n");
	}

	@Test
	public void abstractMethodGetsABody() throws Exception {
		assertBlame(
				"0 	int size();\n" +
				"? 	default void close(String name) {\n" +
				"1 		System.out.println(\"closing \" + name);\n" +
				"1 		if (size() > 0) {\n" +
				"1 			clear();\n" +
				"1 		}\n" +
				"0 	}\n",
				"	int size();\n" +
				"	void close(String name);\n");
	}

	/** RefactoringMiner reports a split, because the comments of the methods are similar. */
	@Test
	public void methodSplitIntoTwo() throws Exception {
		assertBlame(
				"? 	/**\n" +
				"1 	 * Add a request parameter pair to help identify the request this FlashMap\n" +
				"1 	 * should be made available to. If expected parameters are not set, the\n" +
				"0 	 * FlashMap instance will match to requests with any parameters.\n" +
				"? 	 *\n" +
				"1 	 * @param name the name of the expected parameter (never {@code null})\n" +
				"1 	 * @param value the value for the expected parameter (never {@code null})\n" +
				"? 	 */\n" +
				"1 	@Deprecated\n" +
				"1 	public FlashMap setExpectedRequestParam(String name, String value) {\n" +
				"1 		// the value\n" +
				"0 		this.expectedRequestParameters.put(name, value.toString());\n" +
				"1 		return this;\n" +
				"1 	}\n" +
				"? 	/**\n" +
				"0 	 * Provide request parameter pairs to help identify the request this FlashMap\n" +
				"1 	 * should be made available to. If expected parameters are not set, the\n" +
				"0 	 * FlashMap instance will match to requests with any parameters.\n" +
				"? 	 *\n" +
				"0 	 * <p>Although the provided map contain any Object values, only non-\"simple\"\n" +
				"0 	 * value types as defined in {@link BeanUtils#isSimpleValueType} are used.\n" +
				"? 	 *\n" +
				"0 	 * @param params a Map with the names and values of expected parameters.\n" +
				"? 	 */\n" +
				"1 	public FlashMap setExpectedRequestParams(Map<String, ?> params) {\n" +
				"0 		if (params != null) {\n" +
				"0 			for (String name : params.keySet()) {\n" +
				"0 				Object value = params.get(name);\n" +
				"0 				if ((value != null) && BeanUtils.isSimpleValueType(value.getClass())) {\n" +
				"0 					this.expectedRequestParameters.put(name, value.toString());\n" +
				"0 				}\n" +
				"0 			}\n" +
				"0 		}\n" +
				"1 		return this;\n" +
				"0 	}\n",
				"	/**\n" +
				"	 * Provide request parameter pairs to help identify the request this FlashMap\n" +
				"	 * should be made available to. If expected parameters are not set, this\n" +
				"	 * FlashMap instance will match to requests with any parameters.\n" +
				"	 *\n" +
				"	 * <p>Although the provided map contain any Object values, only non-\"simple\"\n" +
				"	 * value types as defined in {@link BeanUtils#isSimpleValueType} are used.\n" +
				"	 *\n" +
				"	 * @param params a Map with the names and values of expected parameters.\n" +
				"	 */\n" +
				"	public void setExpectedRequestParameters(Map<String, ?> params) {\n" +
				"		this.expectedRequestParameters = new LinkedHashMap<String, String>();\n" +
				"		if (params != null) {\n" +
				"			for (String name : params.keySet()) {\n" +
				"				Object value = params.get(name);\n" +
				"				if ((value != null) && BeanUtils.isSimpleValueType(value.getClass())) {\n" +
				"					this.expectedRequestParameters.put(name, value.toString());\n" +
				"				}\n" +
				"			}\n" +
				"		}\n" +
				"	}\n");
	}

	@Test
	public void anonymousClassReplacedWithClass() throws Exception {
		assertBlame(
				"0 	Task task() {\n" +
				"1 		return new SimpleTask();\n" +
				"0 	}\n" +
				"1 	private class SimpleTask implements Task {\n" +
				"1 		@Override\n" +
				"1 		public String name() {\n" +
				"1 			// the name\n" +
				"1 			String name = prefix() + \"task\";\n" +
				"1 			return name.trim();\n" +
				"1 		}\n" +
				"1 		@Override\n" +
				"1 		public int size() {\n" +
				"1 			int size = count() * 2;\n" +
				"1 			return size + 1;\n" +
				"1 		}\n" +
				"1 	}\n",
				"	Task task() {\n" +
				"		return new Task() {\n" +
				"			@Override\n" +
				"			public String name() {\n" +
				"				// the name\n" +
				"				String name = prefix() + \"task\";\n" +
				"				return name.trim();\n" +
				"			}\n" +
				"			@Override\n" +
				"			public int size() {\n" +
				"				int size = count() * 2;\n" +
				"				return size + 1;\n" +
				"			}\n" +
				"		};\n" +
				"	}\n");
	}

	/** The method comes from two methods, in the order of their hash codes, at the commit that added the file. */
	@Test
	public void methodWithInlinedMethodsInAFileAddedLater() throws Exception {
		assertBlame(
				"1 	/** Parses the element. */\n" +
				"1 	@Override\n" +
				"2 	protected Definition parse(Element element, Context parserContext) {\n" +
				"1 		// the builder\n" +
				"1 		Builder builder = Builder.root(Factory.class);\n" +
				"1 		setType(element, builder);\n" +
				"2 		Builder populator = Builder.generic(Populator.class);\n" +
				"2 		populator.addProperty(\"scripts\", locations(scripts));\n" +
				"2 		populator.setSource(parserContext.extractSource(scripts));\n" +
				"1 		return builder.getDefinition();\n" +
				"1 	}\n",
				null,
				"	/** Parses the element. */\n" +
				"	@Override\n" +
				"	protected Definition parse(Element element, Context context) {\n" +
				"		// the builder\n" +
				"		Builder builder = Builder.root(Factory.class);\n" +
				"		setType(element, builder);\n" +
				"		registerPopulator(element, context, builder);\n" +
				"		return builder.getDefinition();\n" +
				"	}\n" +
				"	private void registerPopulator(Element element, Context context, Builder builder) {\n" +
				"		List<Element> scripts = Utils.getChildren(element, \"script\");\n" +
				"		if (scripts.size() > 0) {\n" +
				"			builder.addProperty(\"populator\", createPopulator(scripts, context));\n" +
				"		}\n" +
				"	}\n" +
				"	private Definition createPopulator(List<Element> scripts, Context context) {\n" +
				"		Builder populator = Builder.generic(Populator.class);\n" +
				"		populator.addProperty(\"scripts\", locations(scripts));\n" +
				"		populator.setSource(context.extractSource(scripts));\n" +
				"		return populator.getDefinition();\n" +
				"	}\n");
	}

	@Test
	public void methodsThatWereOneMethodRenamedBefore() throws Exception {
		assertBlame(
				"1 	public Method getWriteMethod() {\n" +
				"0 		return this.writeMethod;\n" +
				"0 	}\n" +
				"2 	public Method getWriteMethodForAccess() {\n" +
				"0 		Set<Method> candidates = this.ambiguousMethods;\n" +
				"0 		if (candidates != null) {\n" +
				"0 			this.ambiguousMethods = null;\n" +
				"0 			logger.warn(\"Ambiguous setters: \" + candidates);\n" +
				"0 		}\n" +
				"0 		return this.writeMethod;\n" +
				"0 	}\n",
				"	public Method writeMethod() {\n" +
				"		Set<Method> candidates = this.ambiguousMethods;\n" +
				"		if (candidates != null) {\n" +
				"			this.ambiguousMethods = null;\n" +
				"			logger.warn(\"Ambiguous setters: \" + candidates);\n" +
				"		}\n" +
				"		return this.writeMethod;\n" +
				"	}\n",
				"	public Method getWriteMethod() {\n" +
				"		Set<Method> candidates = this.ambiguousMethods;\n" +
				"		if (candidates != null) {\n" +
				"			this.ambiguousMethods = null;\n" +
				"			logger.warn(\"Ambiguous setters: \" + candidates);\n" +
				"		}\n" +
				"		return this.writeMethod;\n" +
				"	}\n");
	}

	@Test
	public void statementMovedFromAMethodThatWasDeletedLater() throws Exception {
		assertBlame(
				"2 	void run(String name) {\n" +
				"1 		Parser parser = new Parser(name, registry());\n" +
				"0 		parser.run();\n" +
				"0 		finish(parser.result());\n" +
				"0 	}\n",
				"	void start(String name) {\n" +
				"		Parser parser = new Parser(name);\n" +
				"		run(parser);\n" +
				"		System.out.println(\"start \" + name);\n" +
				"	}\n" +
				"	void run(Parser parser) {\n" +
				"		parser.run();\n" +
				"		finish(parser.result());\n" +
				"	}\n",
				"	void start(String name) {\n" +
				"		Parser parser = new Parser(name, registry());\n" +
				"		run(parser);\n" +
				"		System.out.println(\"start \" + name);\n" +
				"	}\n" +
				"	void run(Parser parser) {\n" +
				"		parser.run();\n" +
				"		finish(parser.result());\n" +
				"	}\n",
				"	void start(String name) {\n" +
				"		run(name);\n" +
				"		System.out.println(\"start \" + name);\n" +
				"	}\n" +
				"	void run(String name) {\n" +
				"		Parser parser = new Parser(name, registry());\n" +
				"		parser.run();\n" +
				"		finish(parser.result());\n" +
				"	}\n");
	}

	@Test
	public void extractedNestedClass() throws Exception {
		assertBlame(
				"0 	private boolean header = false;\n" +
				"1 	public Configurer parameters() {\n" +
				"1 		return new Configurer();\n" +
				"1 	}\n" +
				"0 	public Object build() {\n" +
				"1 		return new Object[] {header};\n" +
				"0 	}\n" +
				"1 	/**\n" +
				"1 	 * Configures the parameters.\n" +
				"1 	 */\n" +
				"1 	@Deprecated\n" +
				"1 	public static class Configurer {\n" +
				"0 		private java.util.Map<String, String> types = new java.util.HashMap<>();\n" +
				"0 		private String parameterName = \"format\";\n" +
				"1 		public Configurer type(String key, String type) {\n" +
				"1 			this.types.put(key, type);\n" +
				"1 			return this;\n" +
				"1 		}\n" +
				"1 		public Configurer parameterName(String parameterName) {\n" +
				"1 			this.parameterName = parameterName;\n" +
				"1 			return this;\n" +
				"1 		}\n" +
				"1 	}\n",
				"	private java.util.Map<String, String> types = new java.util.HashMap<>();\n" +
				"	private String parameterName = \"format\";\n" +
				"	private boolean header = false;\n" +
				"	public A type(String key, String type) {\n" +
				"		this.types.put(key, type);\n" +
				"		return this;\n" +
				"	}\n" +
				"	public A parameterName(String parameterName) {\n" +
				"		this.parameterName = parameterName;\n" +
				"		return this;\n" +
				"	}\n" +
				"	public Object build() {\n" +
				"		return new Object[] {types, parameterName, header};\n" +
				"	}\n");
	}

	/** RefactoringMiner matches the methods, but reports no refactoring. */
	@Test
	public void exceptionsOfAMethodInAnotherOrder() throws Exception {
		assertBlame(
				"0 	/** Loads the class. */\n" +
				"1 	Class<?> load(String name) throws IOException, ClassNotFoundException {\n" +
				"0 		String resolved = resolve(name);\n" +
				"1 		return loader.loadClass(resolved, true);\n" +
				"0 	}\n",
				"	/** Loads the class. */\n" +
				"	Class<?> load(String name) throws ClassNotFoundException, IOException {\n" +
				"		String resolved = resolve(name);\n" +
				"		return loader.loadClass(resolved);\n" +
				"	}\n");
	}

	/** RefactoringMiner matches the methods, but reports no refactoring. */
	@Test
	public void parametersOfAnAbstractMethod() throws Exception {
		assertBlame(
				"0 	protected void detect(final Object handler) {\n" +
				"1 		final Class<?> handlerType = (handler instanceof String) ? getType((String) handler) : handler.getClass();\n" +
				"0 		for (Method method : methods) {\n" +
				"1 			String mapping = getMapping(method, handlerType);\n" +
				"1 			register(handler, method, mapping);\n" +
				"0 		}\n" +
				"0 	}\n" +
				"? 	/**\n" +
				"0 	 * Provides the mapping of a method.\n" +
				"0 	 * @param method the method to create a mapping for\n" +
				"1 	 * @param handlerType the actual type of the handler\n" +
				"0 	 * @return the mapping, or null\n" +
				"0 	 */\n" +
				"1 	protected abstract String getMapping(Method method, Class<?> handlerType);\n",
				"	protected void detect(final Object handler) {\n" +
				"		for (Method method : methods) {\n" +
				"			String mapping = getMapping(beanName, method);\n" +
				"			register(mapping, method);\n" +
				"		}\n" +
				"	}\n" +
				"	/**\n" +
				"	 * Provides the mapping of a method.\n" +
				"	 * @param beanName the name of the bean\n" +
				"	 * @param method the method to create a mapping for\n" +
				"	 * @return the mapping, or null\n" +
				"	 */\n" +
				"	protected abstract String getMapping(String beanName, Method method);\n");
	}

	/** RefactoringMiner does not report the method of the new local class. */
	@Test
	public void methodOfANewLocalClass() throws Exception {
		assertBlame(
				"0 	void first() {\n" +
				"0 		class C {\n" +
				"0 			public C setFoos(String[] foos) { return this; }\n" +
				"0 		}\n" +
				"0 		check(C.class);\n" +
				"0 	}\n" +
				"1 	void second() {\n" +
				"1 		class C {\n" +
				"1 			// indexed\n" +
				"1 			public String getFoos(int i) { return null; }\n" +
				"1 			// not indexed\n" +
				"1 			public C setFoos(String[] foos) { return this; }\n" +
				"1 		}\n" +
				"1 		checkIndexed(C.class);\n" +
				"1 	}\n",
				"	void first() {\n" +
				"		class C {\n" +
				"			public C setFoos(String[] foos) { return this; }\n" +
				"		}\n" +
				"		check(C.class);\n" +
				"	}\n");
	}

	@Test
	public void inlinedMethod() throws Exception {
		assertBlame(
				"0 	void process(String name, String[] locations) {\n" +
				"0 		for (String location : locations) {\n" +
				"0 			try {\n" +
				"1 				String resolved = this.environment.resolve(location);\n" +
				"1 				Resource resource = this.loader.getResource(resolved);\n" +
				"1 				ResourceSource source = (hasText(name) ? new ResourceSource(name, resource) : new ResourceSource(resource));\n" +
				"1 				addSource(source);\n" +
				"0 			}\n" +
				"0 			catch (IllegalArgumentException ex) {\n" +
				"0 				ignore(ex);\n" +
				"0 			}\n" +
				"0 		}\n" +
				"0 	}\n" +
				"1 	private void addSource(ResourceSource source) {\n" +
				"0 		String name = source.getName();\n" +
				"0 		this.sources.put(name, source);\n" +
				"0 		this.names.add(name);\n" +
				"0 	}\n",
				"	void process(String name, String[] locations) {\n" +
				"		for (String location : locations) {\n" +
				"			try {\n" +
				"				processLocation(name, location);\n" +
				"			}\n" +
				"			catch (IllegalArgumentException ex) {\n" +
				"				ignore(ex);\n" +
				"			}\n" +
				"		}\n" +
				"	}\n" +
				"	private void processLocation(String name, String location) {\n" +
				"		String resolved = this.environment.resolve(location);\n" +
				"		Resource resource = this.loader.getResource(resolved);\n" +
				"		AnnotationSource source = (hasText(name) ? new AnnotationSource(name, resource) : new AnnotationSource(resource));\n" +
				"		addSource(source);\n" +
				"	}\n" +
				"	private void addSource(AnnotationSource source) {\n" +
				"		String name = source.getName();\n" +
				"		this.sources.put(name, source);\n" +
				"		this.names.add(name);\n" +
				"	}\n");
	}

	@Test
	public void newStatementInAnExtractedMethod() throws Exception {
		assertBlame(
				"1 	private Request request;\n" +
				"1 	private Response response;\n" +
				"1 	@Before\n" +
				"1 	public void setUp() {\n" +
				"? 		this.request = new Request();\n" +
				"1 		this.request.setContextPath(\"/context\");\n" +
				"? 		this.request.setAttribute(FLASH_MAP, new FlashMap());\n" +
				"1 		this.response = new Response();\n" +
				"1 	}\n" +
				"0 	@Test\n" +
				"0 	public void first() {\n" +
				"0 		View view = new View(\"first\");\n" +
				"0 		view.render(request, response);\n" +
				"0 		assertEquals(303, response.getStatus());\n" +
				"0 	}\n" +
				"0 	@Test\n" +
				"0 	public void second() {\n" +
				"0 		View view = new View(\"second\");\n" +
				"0 		view.render(request, response);\n" +
				"0 		assertEquals(301, response.getStatus());\n" +
				"0 	}\n",
				"	@Test\n" +
				"	public void first() {\n" +
				"		View view = new View(\"first\");\n" +
				"		Request request = new Request();\n" +
				"		Response response = new Response();\n" +
				"		request.setAttribute(FLASH_MAP, new FlashMap());\n" +
				"		view.render(request, response);\n" +
				"		assertEquals(303, response.getStatus());\n" +
				"	}\n" +
				"	@Test\n" +
				"	public void second() {\n" +
				"		View view = new View(\"second\");\n" +
				"		Request request = new Request();\n" +
				"		Response response = new Response();\n" +
				"		request.setAttribute(FLASH_MAP, new FlashMap());\n" +
				"		view.render(request, response);\n" +
				"		assertEquals(301, response.getStatus());\n" +
				"	}\n");
	}

	/** RefactoringMiner does not compare the anonymous classes, whose statements are later in a lambda. */
	@Test
	public void statementsOfAnAnonymousClassThatIsNotCompared() throws Exception {
		assertBlame(
				"0 	void providesTheForm() {\n" +
				"2 		initServlet(wac -> {\n" +
				"0 			wac.registerBeanDefinition(\"viewResolver\", new RootBeanDefinition(TestViewResolver.class));\n" +
				"1 			RootBeanDefinition adapterDef = new RootBeanDefinition(RequestMappingHandlerAdapter.class);\n" +
				"1 			List<HandlerMethodArgumentResolver> argumentResolvers = new ArrayList<HandlerMethodArgumentResolver>();\n" +
				"1 			argumentResolvers.add(new ServletWebArgumentResolverAdapter(new MySpecialArgumentResolver()));\n" +
				"? 		}, FormController.class);\n" +
				"0 	}\n",
				"	void providesTheForm() {\n" +
				"		initDispatcherServlet(FormController.class, new BeanDefinitionRegistrar() {\n" +
				"			public void register(GenericWebApplicationContext wac) {\n" +
				"				wac.registerBeanDefinition(\"viewResolver\", new RootBeanDefinition(TestViewResolver.class));\n" +
				"			}\n" +
				"		});\n" +
				"		servlet.init(new MockServletConfig());\n" +
				"	}\n",
				"	void providesTheForm() {\n" +
				"		initServlet(new ApplicationContextInitializer<GenericWebApplicationContext>() {\n" +
				"			public void initialize(GenericWebApplicationContext wac) {\n" +
				"				wac.registerBeanDefinition(\"viewResolver\", new RootBeanDefinition(TestViewResolver.class));\n" +
				"				RootBeanDefinition adapterDef = new RootBeanDefinition(RequestMappingHandlerAdapter.class);\n" +
				"				List<HandlerMethodArgumentResolver> argumentResolvers = new ArrayList<HandlerMethodArgumentResolver>();\n" +
				"				argumentResolvers.add(new ServletWebArgumentResolverAdapter(new MySpecialArgumentResolver()));\n" +
				"			}\n" +
				"		}, FormController.class);\n" +
				"	}\n");
	}

	/** RefactoringMiner compares the Javadoc of the method that the extracted method calls. */
	@Test
	public void javadocOfAnExtractedMethod() throws Exception {
		assertBlame(
				"0 	/**\n" +
				"0 	 * Retrieves the attributes of the annotation.\n" +
				"0 	 * @return the attributes\n" +
				"0 	 */\n" +
				"0 	Map<String, Object> attributes(Annotation annotation, boolean asString) {\n" +
				"0 		notNull(annotation);\n" +
				"0 		log(annotation);\n" +
				"1 		return attributes(null, annotation, asString);\n" +
				"0 	}\n" +
				"1 	/**\n" +
				"1 	 * Retrieves the attributes of the annotation on an element.\n" +
				"1 	 * @return the attributes\n" +
				"1 	 */\n" +
				"1 	Map<String, Object> attributes(Element element, Annotation annotation, boolean asString) {\n" +
				"1 		return attributes(element, annotation, asString, false);\n" +
				"1 	}\n" +
				"? 	/**\n" +
				"1 	 * Retrieves the attributes with or without placeholders.\n" +
				"? 	 * @param asString whether classes are converted\n" +
				"? 	 * @return the attributes\n" +
				"? 	 */\n" +
				"1 	Map<String, Object> attributes(Element element, Annotation annotation, boolean asString, boolean placeholders) {\n" +
				"? 		Map<String, Object> map = new HashMap<>();\n" +
				"? 		for (Method method : annotation.annotationType().getDeclaredMethods()) {\n" +
				"? 			map.put(method.getName(), adapt(method.invoke(annotation), asString));\n" +
				"? 		}\n" +
				"? 		return map;\n" +
				"1 	}\n",
				"	/**\n" +
				"	 * Retrieves the attributes of the annotation.\n" +
				"	 * @param asString whether classes are converted\n" +
				"	 * @return the attributes\n" +
				"	 */\n" +
				"	Map<String, Object> attributes(Annotation annotation, boolean asString) {\n" +
				"		notNull(annotation);\n" +
				"		log(annotation);\n" +
				"		Map<String, Object> map = new HashMap<>();\n" +
				"		for (Method method : annotation.annotationType().getDeclaredMethods()) {\n" +
				"			map.put(method.getName(), adapt(method.invoke(annotation), asString));\n" +
				"		}\n" +
				"		return map;\n" +
				"	}\n");
	}

	@Test
	public void annotationsOfAMethodInAnotherOrder() throws Exception {
		assertBlame(
				"0 	@Test\n" +
				"0 	@Ignore\n" +
				"0 	public void first() {\n" +
				"0 		check(1);\n" +
				"0 	}\n",
				"	@Ignore\n" +
				"	@Test\n" +
				"	public void first() {\n" +
				"		check(1);\n" +
				"	}\n");
	}

	/** The statements in the lambda of a field are new with the field. */
	@Test
	public void lambdaOfANewField() throws Exception {
		assertBlame(
				"0 	int size;\n" +
				"1 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"1 		if (comparison != 0) {\n" +
				"1 			return comparison;\n" +
				"1 		}\n" +
				"1 		return Integer.compare(type2.size(), type1.size());\n" +
				"1 	};\n",
				"	int size;\n");
	}

	@Test
	public void lambdaOfAFieldInANewClass() throws Exception {
		assertBlame(
				"1 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"1 		if (comparison != 0) {\n" +
				"1 			return comparison;\n" +
				"1 		}\n" +
				"1 		return Integer.compare(type2.size(), type1.size());\n" +
				"1 	};\n",
				(String) null);
	}

	@Test
	public void lambdaOfARenamedField() throws Exception {
		assertBlame(
				"1 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"0 		if (comparison != 0) {\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"0 		return Integer.compare(type2.size(), type1.size());\n" +
				"0 	};\n" +
				"0 	void sort(List<Type> types) {\n" +
				"1 		types.sort(COMPARATOR);\n" +
				"0 	}\n",
				"	static final Comparator<Type> QUALITY_COMPARATOR = (type1, type2) -> {\n" +
				"		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"		if (comparison != 0) {\n" +
				"			return comparison;\n" +
				"		}\n" +
				"		return Integer.compare(type2.size(), type1.size());\n" +
				"	};\n" +
				"	void sort(List<Type> types) {\n" +
				"		types.sort(QUALITY_COMPARATOR);\n" +
				"	}\n");
	}

	@Test
	public void changedStatementsInTheLambdaOfAField() throws Exception {
		assertBlame(
				"0 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"0 		if (comparison != 0) {\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"1 		int size1 = type1.parameters().size();\n" +
				"1 		int size2 = type2.parameters().size();\n" +
				"1 		return Integer.compare(size2, size1);\n" +
				"0 	};\n",
				"	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"		if (comparison != 0) {\n" +
				"			return comparison;\n" +
				"		}\n" +
				"		return Integer.compare(type2.size(), type1.size());\n" +
				"	};\n");
	}

	@Test
	public void lambdaOfAFieldThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"1 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"0 		if (comparison != 0) {\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"0 		return Integer.compare(type2.size(), type1.size());\n" +
				"? 	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"			if (comparison != 0) {\n" +
				"				return comparison;\n" +
				"			}\n" +
				"			return Integer.compare(type2.size(), type1.size());\n" +
				"		}\n" +
				"	};\n");
	}

	@Test
	public void equalStatementsInTheLambdaOfAField() throws Exception {
		assertBlame(
				"0 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		if (type1.isAny()) {\n" +
				"1 			return 1;\n" +
				"1 		}\n" +
				"0 		if (type1.isWildcard()) {\n" +
				"0 			return 1;\n" +
				"0 		}\n" +
				"2 		if (type1.isEmpty()) {\n" +
				"2 			return 1;\n" +
				"2 		}\n" +
				"0 		return 0;\n" +
				"0 	};\n",
				"	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"		if (type1.isWildcard()) {\n" +
				"			return 1;\n" +
				"		}\n" +
				"		return 0;\n" +
				"	};\n",
				"	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"		if (type1.isAny()) {\n" +
				"			return 1;\n" +
				"		}\n" +
				"		if (type1.isWildcard()) {\n" +
				"			return 1;\n" +
				"		}\n" +
				"		return 0;\n" +
				"	};\n");
	}

	@Test
	public void wrappedStatementInTheLambdaOfAField() throws Exception {
		assertBlame(
				"0 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		int comparison = Double.compare(\n" +
				"1 				type2.quality(), type1.quality());\n" +
				"0 		if (comparison != 0) {\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"0 		return Integer.compare(type2.size(), type1.size());\n" +
				"0 	};\n",
				"	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"		if (comparison != 0) {\n" +
				"			return comparison;\n" +
				"		}\n" +
				"		return Integer.compare(type2.size(), type1.size());\n" +
				"	};\n");
	}

	@Test
	public void lambdaOfAFieldThatWasAnAnonymousClassWithAChange() throws Exception {
		assertBlame(
				"2 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		if (type1.isAny()) {\n" +
				"1 			return 2;\n" +
				"0 		}\n" +
				"0 		return 0;\n" +
				"? 	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			if (type1.isAny()) {\n" +
				"				return 1;\n" +
				"			}\n" +
				"			return 0;\n" +
				"		}\n" +
				"	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			if (type1.isAny()) {\n" +
				"				return 2;\n" +
				"			}\n" +
				"			return 0;\n" +
				"		}\n" +
				"	};\n");
	}

	@Test
	public void commentsInTheLambdaOfAFieldThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"? 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		// compares the quality\n" +
				"0 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"0 		if (comparison != 0) { // different\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"1 		// equal\n" +
				"0 		return 0;\n" +
				"? 	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			// compares\n" +
				"			int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"			if (comparison != 0) { // different\n" +
				"				return comparison;\n" +
				"			}\n" +
				"			return 0;\n" +
				"		}\n" +
				"	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			// compares the quality\n" +
				"			int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"			if (comparison != 0) { // different\n" +
				"				return comparison;\n" +
				"			}\n" +
				"			// equal\n" +
				"			return 0;\n" +
				"		}\n" +
				"	};\n");
	}

	@Test
	public void commentsAddedAndChangedWithTheLambdaOfAFieldThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"? 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"1 		// compares the quality of the types\n" +
				"0 		int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"0 		// the first difference counts\n" +
				"0 		if (comparison != 0) {\n" +
				"0 			return comparison;\n" +
				"0 		}\n" +
				"1 		// equal\n" +
				"0 		return 0;\n" +
				"? 	};\n",
				"	static final Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			// compares the quality\n" +
				"			int comparison = Double.compare(type2.quality(), type1.quality());\n" +
				"			// the first difference counts\n" +
				"			if (comparison != 0) {\n" +
				"				return comparison;\n" +
				"			}\n" +
				"			return 0;\n" +
				"		}\n" +
				"	};\n");
	}

	@Test
	public void commentsInTheLambdaOfAChangedFieldThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"? 	static final Order<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		// compares the quality\n" +
				"0 		return Double.compare(type2.quality(), type1.quality());\n" +
				"? 	};\n",
				"	static Comparator<Type> COMPARATOR = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			// compares the quality\n" +
				"			return Double.compare(type2.quality(), type1.quality());\n" +
				"		}\n" +
				"	};\n");
	}

	@Test
	public void commentsInTheLambdaOfARenamedFieldThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"? 	static final Comparator<Type> COMPARATOR = (type1, type2) -> {\n" +
				"0 		// compares the quality\n" +
				"0 		return Double.compare(type2.quality(), type1.quality());\n" +
				"? 	};\n" +
				"0 	void sort(List<Type> types) {\n" +
				"1 		types.sort(COMPARATOR);\n" +
				"0 	}\n",
				"	static final Comparator<Type> QUALITY = new Comparator<Type>() {\n" +
				"		@Override\n" +
				"		public int compare(Type type1, Type type2) {\n" +
				"			// compares the quality\n" +
				"			return Double.compare(type2.quality(), type1.quality());\n" +
				"		}\n" +
				"	};\n" +
				"	void sort(List<Type> types) {\n" +
				"		types.sort(QUALITY);\n" +
				"	}\n");
	}

	@Test
	public void trackedCommentInTheLambdaOfAFieldThatWasAnAnonymousClass() throws Exception {
		String anonymousClass = "class A {\n" +
				"	static final Runnable TASK = new Runnable() {\n" +
				"		@Override\n" +
				"		public void run() {\n" +
				"			// %s\n" +
				"			start();\n" +
				"		}\n" +
				"	};\n" +
				"}\n";
		r.commit(PATH, String.format(anonymousClass, "starts"), "commit 0");
		String changed = r.commit(PATH, String.format(anonymousClass, "starts the task"), "commit 1");
		String lambda = r.commit(PATH, "class A {\n" +
				"	static final Runnable TASK = () -> {\n" +
				"		// starts the task\n" +
				"		start();\n" +
				"	};\n" +
				"}\n", "commit 2");
		CommentTrackerImpl tracker = new CommentTrackerImpl(r.git.getRepository(), lambda, PATH, "TASK", 2, CodeElementType.LINE_COMMENT, 3, 3);
		assertEquals(changed, tracker.blame().getCommitId());
	}

	@Test
	public void closingLineOfALambdaChanged() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"0 		init(w -> {\n" +
				"0 			a(w);\n" +
				"1 		}, Bar.class);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(w -> {\n" +
				"			a(w);\n" +
				"		}, Foo.class);\n" +
				"	}\n");
	}

	@Test
	public void closingLineOfALambdaThatReplacedAOneLineStatement() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"1 		init(w -> {\n" +
				"1 			a(w);\n" +
				"1 		}, Foo.class);\n" +
				"0 		check();\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		initWith(Foo.class);\n" +
				"		check();\n" +
				"	}\n");
	}

	@Test
	public void closingLineOfALambdaWithOtherChanges() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"1 		if (x) {\n" +
				"1 			init(5, w -> {\n" +
				"0 				a(w);\n" +
				"1 				b(w);\n" +
				"0 			}, Foo.class);\n" +
				"1 		}\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(w -> {\n" +
				"			a(w);\n" +
				"		}, Foo.class);\n" +
				"	}\n");
	}

	@Test
	public void lastLineAfterTheClosingLineOfALambda() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"0 		init(w -> {\n" +
				"0 			a(w);\n" +
				"1 		}, Bar.class,\n" +
				"0 		executor);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(w -> {\n" +
				"			a(w);\n" +
				"		}, Foo.class,\n" +
				"		executor);\n" +
				"	}\n");
	}

	@Test
	public void closingLineOfALambdaThatWasAnAnonymousClass() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"1 		init(() -> {\n" +
				"0 			a();\n" +
				"0 		}, Foo.class);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(new Runnable() {\n" +
				"			public void run() {\n" +
				"				a();\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"	}\n");
	}

	@Test
	public void closingLineOfALambdaWithAChangedCatchClause() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"1 		Runnable runnable = () -> {\n" +
				"? 			try {\n" +
				"? 				stop();\n" +
				"? 			}\n" +
				"1 			catch (Throwable e) {\n" +
				"? 				fail(e);\n" +
				"? 			}\n" +
				"0 		};\n" +
				"0 		execute(runnable);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		Runnable runnable = new Runnable() {\n" +
				"			@Override\n" +
				"			public void run() {\n" +
				"				try {\n" +
				"					stop();\n" +
				"				}\n" +
				"				catch (RuntimeException e) {\n" +
				"					fail(e);\n" +
				"				}\n" +
				"			}\n" +
				"		};\n" +
				"		execute(runnable);\n" +
				"	}\n");
	}

	@Test
	public void closingLineOfAnAnonymousClassChanged() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"0 		init(new Runnable() {\n" +
				"0 			public void run() {\n" +
				"0 				a();\n" +
				"0 			}\n" +
				"1 		}, Bar.class);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(new Runnable() {\n" +
				"			public void run() {\n" +
				"				a();\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"	}\n");
	}

	@Test
	public void openingAndClosingLineOfAnAnonymousClassWithAChangedBody() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"0 		init(new Runnable() {\n" +
				"0 			public void run() {\n" +
				"0 				a();\n" +
				"1 				b();\n" +
				"0 			}\n" +
				"0 		}, Foo.class);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(new Runnable() {\n" +
				"			public void run() {\n" +
				"				a();\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"	}\n");
	}

	@Test
	public void openingAndClosingLineOfAnAnonymousClassChanged() throws Exception {
		assertBlame(
				"0 	void m() {\n" +
				"1 		init(new Runnable() {\n" +
				"0 			public void run() {\n" +
				"0 				a();\n" +
				"0 			}\n" +
				"1 		}, Foo.class);\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		init(Foo.class, new Runnable() {\n" +
				"			public void run() {\n" +
				"				a();\n" +
				"			}\n" +
				"		});\n" +
				"	}\n");
	}

	/** A new call that is equal to earlier calls of the method is credited to its own commit. */
	@Test
	public void callAddedAfterEqualCalls() throws Exception {
		assertBlame("0 	void m() {\n" +
				"0 		r = get();\n" +
				"0 		one();\n" +
				"0 		r = get();\n" +
				"0 		two();\n" +
				"1 		r = get();\n" +
				"1 		three();\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		r = get();\n" +
				"		one();\n" +
				"		r = get();\n" +
				"		two();\n" +
				"	}\n");
	}

	/** A new break is credited to its own commit, although another case already had one. */
	@Test
	public void breakAddedAfterAnEqualBreak() throws Exception {
		assertBlame("0 	void m() {\n" +
				"0 		switch (x) {\n" +
				"0 			case A:\n" +
				"0 				one();\n" +
				"0 				break;\n" +
				"0 			case B:\n" +
				"0 				two();\n" +
				"1 				break;\n" +
				"0 		}\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		switch (x) {\n" +
				"			case A:\n" +
				"				one();\n" +
				"				break;\n" +
				"			case B:\n" +
				"				two();\n" +
				"		}\n" +
				"	}\n");
	}

	/** The return statement of the lambda is equal to the one of the older anonymous class. */
	@Test
	public void lambdaNextToAnAnonymousClassWithAnEqualStatement() throws Exception {
		assertBlame("0 	void m() {\n" +
				"0 		keep(Foo.class, new R() {\n" +
				"0 			public Object r(C w) {\n" +
				"0 				first(w);\n" +
				"0 				return null;\n" +
				"0 			}\n" +
				"0 		});\n" +
				"2 		init(w -> {\n" +
				"1 			second(w);\n" +
				"1 			third(w);\n" +
				"1 			return null;\n" +
				"1 		}, Foo.class);\n" +
				"0 		check();\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		keep(Foo.class, new R() {\n" +
				"			public Object r(C w) {\n" +
				"				first(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		});\n" +
				"		check();\n" +
				"	}\n",
				"	void m() {\n" +
				"		keep(Foo.class, new R() {\n" +
				"			public Object r(C w) {\n" +
				"				first(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		});\n" +
				"		init(new I<C>() {\n" +
				"			public Object i(C w) {\n" +
				"				second(w);\n" +
				"				third(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"		check();\n" +
				"	}\n");
	}

	/** The equal statements are still told apart, when a commit only moved the method. */
	@Test
	public void equalStatementsOfAMethodThatMoved() throws Exception {
		assertBlame("2 	int count;\n" +
				"0 	void m() {\n" +
				"0 		keep(Foo.class, new R() {\n" +
				"0 			public Object r(C w) {\n" +
				"0 				first(w);\n" +
				"0 				return null;\n" +
				"0 			}\n" +
				"0 		});\n" +
				"3 		init(w -> {\n" +
				"1 			second(w);\n" +
				"1 			third(w);\n" +
				"1 			return null;\n" +
				"1 		}, Foo.class);\n" +
				"0 		check();\n" +
				"0 	}\n",
				"	void m() {\n" +
				"		keep(Foo.class, new R() {\n" +
				"			public Object r(C w) {\n" +
				"				first(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		});\n" +
				"		check();\n" +
				"	}\n",
				"	void m() {\n" +
				"		keep(Foo.class, new R() {\n" +
				"			public Object r(C w) {\n" +
				"				first(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		});\n" +
				"		init(new I<C>() {\n" +
				"			public Object i(C w) {\n" +
				"				second(w);\n" +
				"				third(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"		check();\n" +
				"	}\n",
				"	int count;\n" +
				"	void m() {\n" +
				"		keep(Foo.class, new R() {\n" +
				"			public Object r(C w) {\n" +
				"				first(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		});\n" +
				"		init(new I<C>() {\n" +
				"			public Object i(C w) {\n" +
				"				second(w);\n" +
				"				third(w);\n" +
				"				return null;\n" +
				"			}\n" +
				"		}, Foo.class);\n" +
				"		check();\n" +
				"	}\n");
	}
}
