package org.codetracker.blame;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.commons.io.IOUtils;
import org.codetracker.FileTrackerWithLocalFilesImpl;
import org.codetracker.blame.util.BlameFormatter;
import org.codetracker.blame.util.TabularPrint;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.refactoringminer.astDiff.utils.URLHelper;

public class CodeTrackerBlameWithLocalFilesTest {

    @ParameterizedTest
    @CsvSource({
        "https://github.com/Alluxio/alluxio/commit/9aeefcd8120bb3b89cdb437d8c32d2ed84b8a825, servers/src/main/java/tachyon/worker/block/allocator/MaxFreeAllocator.java, /src/test/resources/blame/blameTestWithLocalRepo1.txt",
        "https://github.com/pouryafard75/DiffBenchmark/commit/5b33dc6f8cfcf8c0e31966c035b0406eca97ec76, src/main/java/dat/MakeIntels.java, /src/test/resources/blame/blameTestWithLocalRepo2.txt",
        "https://github.com/checkstyle/checkstyle/commit/119fd4fb33bef9f5c66fc950396669af842c21a3, src/main/java/com/puppycrawl/tools/checkstyle/Checker.java, /src/test/resources/blame/blameTestWithLocalRepo3.txt",
        "https://github.com/javaparser/javaparser/commit/97555053af3025556efe1a168fd7943dac28a2a6, javaparser-core/src/main/java/com/github/javaparser/printer/lexicalpreservation/Difference.java, /src/test/resources/blame/blameTestWithLocalRepo4.txt",
        "https://github.com/javaparser/javaparser/commit/97555053af3025556efe1a168fd7943dac28a2a6, javaparser-symbol-solver-core/src/main/java/com/github/javaparser/symbolsolver/javaparsermodel/contexts/MethodCallExprContext.java, /src/test/resources/blame/blameTestWithLocalRepo5.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/AbstractMessageConverterMethodProcessor.java, /src/test/resources/blame/blameTestWithLocalRepo6.txt",
        "https://github.com/junit-team/junit5/commit/77cfe71e7f787c59626198e25350545f41e968bd, junit-jupiter-engine/src/main/java/org/junit/jupiter/engine/descriptor/ClassTestDescriptor.java, /src/test/resources/blame/blameTestWithLocalRepo7.txt",
        "https://github.com/hibernate/hibernate-orm/commit/8bd79b29cfa7b2d539a746dc356d60b66e1e596b, hibernate-core/src/main/java/org/hibernate/cfg/AnnotationBinder.java, /src/test/resources/blame/blameTestWithLocalRepo8.txt",
        "https://github.com/apache/flink/commit/9e936a5f8198b0059e9b5fba33163c2bbe3efbdd, flink-streaming-java/src/main/java/org/apache/flink/streaming/api/datastream/DataStream.java, /src/test/resources/blame/blameTestWithLocalRepo9.txt",
        "https://github.com/checkstyle/checkstyle/commit/119fd4fb33bef9f5c66fc950396669af842c21a3, src/main/java/com/puppycrawl/tools/checkstyle/TreeWalker.java, /src/test/resources/blame/blameTestWithLocalRepo10.txt",
        "https://github.com/apache/commons-lang/commit/a36c903d4f1065bc59f5e6d2bb0f9d92a5e71d83, src/main/java/org/apache/commons/lang3/time/DateUtils.java, /src/test/resources/blame/blameTestWithLocalRepo11.txt",
        "https://github.com/apache/commons-lang/commit/a36c903d4f1065bc59f5e6d2bb0f9d92a5e71d83, src/main/java/org/apache/commons/lang3/time/DurationFormatUtils.java, /src/test/resources/blame/blameTestWithLocalRepo12.txt",
        "https://github.com/checkstyle/checkstyle/commit/119fd4fb33bef9f5c66fc950396669af842c21a3, src/main/java/com/puppycrawl/tools/checkstyle/checks/coding/FinalLocalVariableCheck.java, /src/test/resources/blame/blameTestWithLocalRepo13.txt",
        "https://github.com/apache/flink/commit/9e936a5f8198b0059e9b5fba33163c2bbe3efbdd, flink-runtime/src/main/java/org/apache/flink/runtime/dispatcher/DispatcherRestEndpoint.java, /src/test/resources/blame/blameTestWithLocalRepo14.txt",
        "https://github.com/junit-team/junit4/commit/02c328028b4d32c15bbf0becc9838e54ecbafcbf, src/main/java/org/junit/runners/BlockJUnit4ClassRunner.java, /src/test/resources/blame/blameTestWithLocalRepo15.txt",
        "https://github.com/square/okhttp/commit/5224f3045ba9b171fce521777edf389f9206173c, okhttp/src/main/java/okhttp3/internal/http2/Http2Connection.java, /src/test/resources/blame/blameTestWithLocalRepo16.txt",
        "https://github.com/apache/hadoop/commit/9c3fc3ef2865164aa5f121793ac914cfeb21a181, hadoop-yarn-project/hadoop-yarn/hadoop-yarn-server/hadoop-yarn-server-resourcemanager/src/main/java/org/apache/hadoop/yarn/server/resourcemanager/scheduler/fifo/FifoScheduler.java, /src/test/resources/blame/blameTestWithLocalRepo17.txt",
        "https://github.com/mockito/mockito/commit/077562ea54f1fa87ff8dd233c3060ddbf0f1ce26, src/main/java/org/mockito/internal/invocation/MatchersBinder.java, /src/test/resources/blame/blameTestWithLocalRepo18.txt",
        "https://github.com/hibernate/hibernate-search/commit/5b778035965d7588ad1d1ae522c4bafebd3a0e16, engine/src/main/java/org/hibernate/search/backend/impl/StreamingOperationDispatcher.java, /src/test/resources/blame/blameTestWithLocalRepo19.txt",
        "https://github.com/eclipse/jetty.project/commit/fc5dd874f3deda71e6cd42af994a5af5cb6be4af, jetty-http2/http2-server/src/main/java/org/eclipse/jetty/http2/server/HttpTransportOverHTTP2.java, /src/test/resources/blame/blameTestWithLocalRepo20.txt",
        "https://github.com/pmd/pmd/commit/d528dcd5d45582229ab3410deb7c40b2143d015d, pmd-java/src/main/java/net/sourceforge/pmd/lang/java/typeresolution/ClassTypeResolver.java, /src/test/resources/blame/blameTestWithLocalRepo21.txt",
        "https://github.com/apache/tomcat/commit/dbc805e237b98834a7b7afb6da7be44da428c399, java/org/apache/coyote/http2/ConnectionSettings.java, /src/test/resources/blame/blameTestWithLocalRepo22.txt",
        "https://github.com/apache/ant/commit/2943e6c208b4152e8d3142168c67a3a23509ba2e, proposal/myrmidon/src/test/org/apache/myrmidon/components/property/test/DefaultPropertyResolverTestCase.java, /src/test/resources/blame/blameTestWithLocalRepo23.txt",
        "https://github.com/apache/ant/commit/f382fa32eec7260111db0d67ae9c90dee2d6de0b, proposal/myrmidon/src/java/org/apache/aut/vfs/impl/DefaultProviderContext.java, /src/test/resources/blame/blameTestWithLocalRepo24.txt",
        "https://github.com/apache/ant/commit/a5598c47d123f149d442fde20753321ab39658eb, proposal/myrmidon/src/main/org/apache/tools/todo/taskdefs/perforce/P4Submit.java, /src/test/resources/blame/blameTestWithLocalRepo25.txt",
        "https://github.com/apache/ant/commit/3244e244c928cd5372c33e30e0605ed69b35af49, proposal/myrmidon/src/todo/org/apache/tools/ant/util/regexp/JakartaOroRegexp.java, /src/test/resources/blame/blameTestWithLocalRepo26.txt",
        "https://github.com/apache/ant/commit/a5598c47d123f149d442fde20753321ab39658eb, proposal/myrmidon/src/main/org/apache/tools/todo/util/regexp/JakartaOroRegexp.java, /src/test/resources/blame/blameTestWithLocalRepo27.txt",
        "https://github.com/apache/ant/commit/a5598c47d123f149d442fde20753321ab39658eb, proposal/myrmidon/src/main/org/apache/tools/todo/util/regexp/Jdk14RegexpRegexp.java, /src/test/resources/blame/blameTestWithLocalRepo28.txt",
        "https://github.com/apache/ant/commit/a5598c47d123f149d442fde20753321ab39658eb, proposal/myrmidon/src/main/org/apache/tools/todo/util/regexp/JakartaRegexpRegexp.java, /src/test/resources/blame/blameTestWithLocalRepo29.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/main/java/org/springframework/context/annotation/ConfigurationClassPostProcessor.java, /src/test/resources/blame/blameTestWithLocalRepo30.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/test/java/org/springframework/context/annotation/AbstractCircularImportDetectionTests.java, /src/test/resources/blame/blameTestWithLocalRepo31.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-web/src/main/java/org/springframework/web/util/UriComponents.java, /src/test/resources/blame/blameTestWithLocalRepo32.txt",
        "https://github.com/mockito/mockito/commit/077562ea54f1fa87ff8dd233c3060ddbf0f1ce26, src/test/java/org/mockito/internal/util/reflection/GenericMasterTest.java, /src/test/resources/blame/blameTestWithLocalRepo33.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/test/java/org/springframework/context/annotation/AnnotationConfigApplicationContextTests.java, /src/test/resources/blame/blameTestWithLocalRepo34.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/test/java/org/springframework/context/annotation/configuration/ConfigurationBeanNameTests.java, /src/test/resources/blame/blameTestWithLocalRepo35.txt",
        "https://github.com/mockito/mockito/commit/077562ea54f1fa87ff8dd233c3060ddbf0f1ce26, src/test/java/org/mockitousage/basicapi/ReplacingObjectMethodsTest.java, /src/test/resources/blame/blameTestWithLocalRepo36.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/test/java/org/springframework/context/annotation/PropertySourceAnnotationTests.java, /src/test/resources/blame/blameTestWithLocalRepo37.txt",
        "https://github.com/mockito/mockito/commit/077562ea54f1fa87ff8dd233c3060ddbf0f1ce26, src/test/java/org/mockitousage/basicapi/MocksSerializationTest.java, /src/test/resources/blame/blameTestWithLocalRepo38.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/main/java/org/springframework/context/annotation/ConfigurationClassParser.java, /src/test/resources/blame/blameTestWithLocalRepo39.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-beans/src/test/java/org/springframework/beans/ExtendedBeanInfoTests.java, /src/test/resources/blame/blameTestWithLocalRepo40.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-webmvc/src/test/java/org/springframework/web/servlet/view/RedirectViewTests.java, /src/test/resources/blame/blameTestWithLocalRepo41.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-webmvc/src/main/java/org/springframework/web/servlet/handler/AbstractHandlerMethodMapping.java, /src/test/resources/blame/blameTestWithLocalRepo42.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-core/src/main/java/org/springframework/core/io/support/PathMatchingResourcePatternResolver.java, /src/test/resources/blame/blameTestWithLocalRepo43.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-web/src/main/java/org/springframework/http/MediaType.java, /src/test/resources/blame/blameTestWithLocalRepo44.txt",
        "https://github.com/square/okhttp/commit/5224f3045ba9b171fce521777edf389f9206173c, okhttp-tests/src/test/java/okhttp3/UrlComponentEncodingTester.java, /src/test/resources/blame/blameTestWithLocalRepo45.txt",
        "https://github.com/spring-projects/spring-framework/commit/8e9a553517de71a21415f5d3e44b87e6024b609a, spring-core/src/main/java/org/springframework/util/ConcurrentLruCache.java, /src/test/resources/blame/blameTestWithLocalRepo46.txt",
        "https://github.com/OpenGamma/Strata/commit/931b8107c959c1c42e0f57777d1a2ef6382f0375, modules/basics/src/main/java/com/opengamma/strata/basics/schedule/StandardRollConventions.java, /src/test/resources/blame/blameTestWithLocalRepo47.txt",
        "https://github.com/spring-projects/spring-framework/commit/b325c74216fd9564a36602158fa1269e2e832874, spring-context/src/main/java/org/springframework/scheduling/concurrent/package-info.java, /src/test/resources/blame/blameTestWithLocalRepo48.txt",
        "https://github.com/spring-projects/spring-framework/commit/8e9a553517de71a21415f5d3e44b87e6024b609a, spring-test/src/test/java/org/springframework/test/context/transaction/manager/PrimaryTransactionManagerTests.java, /src/test/resources/blame/blameTestWithLocalRepo49.txt",
        "https://github.com/eclipse/jgit/commit/bd1a82502680b5de5bf86f6c4470185fd1602386, org.eclipse.jgit/src/org/eclipse/jgit/internal/storage/pack/PackWriter.java, /src/test/resources/blame/blameTestUntilCommitZero.txt",
        "https://github.com/JetBrains/intellij-community/commit/ecb1bb9d4d484ae63ee77f8ad45bdce154db9356, java/compiler/impl/src/com/intellij/compiler/CompilerManagerImpl.java, /src/test/resources/blame/blameTestUntilCommitZero2.txt",
        "https://github.com/JetBrains/intellij-community/commit/ecb1bb9d4d484ae63ee77f8ad45bdce154db9356, java/compiler/impl/src/com/intellij/compiler/actions/CompileDirtyAction.java, /src/test/resources/blame/blameTestUntilCommitZero3.txt"
    })
    public void testBlameWithLocalRepoUsingFileTracker(String url, String filePath, String testResultFileName) throws Exception {
        String expectedFilePath = System.getProperty("user.dir") + testResultFileName;
        String cloneURL = URLHelper.getRepo(url);
        String commitId = URLHelper.getCommit(url);
        FileTrackerWithLocalFilesImpl fileTracker = new FileTrackerWithLocalFilesImpl(cloneURL, commitId, filePath);
        fileTracker.blame();
        BlameFormatter blameFormatter = new BlameFormatter(fileTracker.getLines());
        List<String[]> results = blameFormatter.make(fileTracker.getBlameInfo());
        String actual = TabularPrint.make(results);
        assertEqualWithFile(expectedFilePath, actual);
    }

    private void assertEqualWithFile(String expectedResultPath, String actual) throws IOException {
        String expected = IOUtils.toString(
                new FileInputStream(expectedResultPath),
                StandardCharsets.UTF_8
        );
        Assertions.assertEquals(expected, actual);
    }
}
