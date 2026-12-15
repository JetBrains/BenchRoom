package org.jetbrains.research.benchmark.assistant.util.testoutput

val uncompilableMavenOutput = """
        [INFO] Scanning for projects...
        [INFO] 
        [INFO] -----------------------< org.example:calculator >-----------------------
        [INFO] Building calculator 1.0-SNAPSHOT
        [INFO]   from pom.xml
        [INFO] --------------------------------[ jar ]---------------------------------
        [INFO] 
        [INFO] --- resources:3.3.1:resources (default-resources) @ calculator ---
        [INFO] Copying 0 resource from src/main/resources to target/classes
        [INFO] 
        [INFO] --- compiler:3.13.0:compile (default-compile) @ calculator ---
        [INFO] Nothing to compile - all classes are up to date.
        [INFO] 
        [INFO] --- kotlin:2.2.0:compile (compile) @ calculator ---
        [INFO] 
        [INFO] --- resources:3.3.1:testResources (default-testResources) @ calculator ---
        [INFO] Copying 0 resource from src/test/resources to target/test-classes
        [INFO] 
        [INFO] --- compiler:3.13.0:testCompile (default-testCompile) @ calculator ---
        [INFO] Recompiling the module because of changed dependency.
        [INFO] 
        [INFO] --- kotlin:2.2.0:test-compile (test-compile) @ calculator ---
        [ERROR] file:///workspace/calculator/src/test/kotlin/SumTest.kt:28:25 Unresolved reference 'product'.
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD FAILURE
        [INFO] ------------------------------------------------------------------------
        [INFO] Total time:  1.904 s
        [INFO] Finished at: 2025-11-04T09:49:47+01:00
        [INFO] ------------------------------------------------------------------------
        [ERROR] Failed to execute goal org.jetbrains.kotlin:kotlin-maven-plugin:2.2.0:test-compile (test-compile) on project calculator: Compilation failure
        [ERROR] file:///workspace/calculator/src/test/kotlin/SumTest.kt:28:25 Unresolved reference 'product'.
        [ERROR] 
        [ERROR] -> [Help 1]
        [ERROR] 
        [ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.
        [ERROR] Re-run Maven using the -X switch to enable full debug logging.
        [ERROR] 
        [ERROR] For more information about the errors and possible solutions, please read the following articles:
        [ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/MojoFailureException
    """.trimIndent()

val failingMavenOutput = """
        [INFO] Scanning for projects...
        [INFO] 
        [INFO] -----------------------< org.example:calculator >-----------------------
        [INFO] Building calculator 1.0-SNAPSHOT
        [INFO]   from pom.xml
        [INFO] --------------------------------[ jar ]---------------------------------
        [INFO] 
        [INFO] --- resources:3.3.1:resources (default-resources) @ calculator ---
        [INFO] Copying 0 resource from src/main/resources to target/classes
        [INFO] 
        [INFO] --- compiler:3.13.0:compile (default-compile) @ calculator ---
        [INFO] Nothing to compile - all classes are up to date.
        [INFO] 
        [INFO] --- kotlin:2.2.0:compile (compile) @ calculator ---
        [INFO] 
        [INFO] --- resources:3.3.1:testResources (default-testResources) @ calculator ---
        [INFO] Copying 0 resource from src/test/resources to target/test-classes
        [INFO] 
        [INFO] --- compiler:3.13.0:testCompile (default-testCompile) @ calculator ---
        [INFO] Recompiling the module because of changed dependency.
        [INFO] 
        [INFO] --- kotlin:2.2.0:test-compile (test-compile) @ calculator ---
        [INFO] 
        [INFO] --- surefire:2.22.2:test (default-test) @ calculator ---
        [INFO] 
        [INFO] -------------------------------------------------------
        [INFO]  T E S T S
        [INFO] -------------------------------------------------------
        [INFO] Running SumTest
        [ERROR] Tests run: 2, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 0.015 s <<< FAILURE! - in SumTest
        [ERROR] testNull  Time elapsed: 0.003 s  <<< ERROR!
        java.lang.NullPointerException
                at SumTest.testNull(SumTest.kt:13)

        [INFO] 
        [INFO] Results:
        [INFO] 
        [ERROR] Errors: 
        [ERROR]   SumTest.testNull:13 » NullPointer
        [INFO] 
        [ERROR] Tests run: 2, Failures: 0, Errors: 1, Skipped: 0
        [INFO] 
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD FAILURE
        [INFO] ------------------------------------------------------------------------
        [INFO] Total time:  2.396 s
        [INFO] Finished at: 2025-11-04T09:51:15+01:00
        [INFO] ------------------------------------------------------------------------
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:2.22.2:test (default-test) on project calculator: There are test failures.
        [ERROR] 
        [ERROR] Please refer to /workspace/calculator/target/surefire-reports for the individual test results.
        [ERROR] Please refer to dump files (if any exist) [date].dump, [date]-jvmRun[N].dump and [date].dumpstream.
        [ERROR] -> [Help 1]
        [ERROR] 
        [ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.
        [ERROR] Re-run Maven using the -X switch to enable full debug logging.
        [ERROR] 
        [ERROR] For more information about the errors and possible solutions, please read the following articles:
        [ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/MojoFailureException
    """.trimIndent()

val failingMavenOutputWithMultipleTestSuites = """
        [INFO] Scanning for projects...
        [INFO] 
        [INFO] -----------------------< org.example:calculator >-----------------------
        [INFO] Building calculator 1.0-SNAPSHOT
        [INFO]   from pom.xml
        [INFO] --------------------------------[ jar ]---------------------------------
        [INFO] 
        [INFO] --- resources:3.3.1:resources (default-resources) @ calculator ---
        [INFO] Copying 0 resource from src/main/resources to target/classes
        [INFO] 
        [INFO] --- compiler:3.13.0:compile (default-compile) @ calculator ---
        [INFO] Nothing to compile - all classes are up to date.
        [INFO] 
        [INFO] --- kotlin:2.2.0:compile (compile) @ calculator ---
        [INFO] 
        [INFO] --- resources:3.3.1:testResources (default-testResources) @ calculator ---
        [INFO] Copying 0 resource from src/test/resources to target/test-classes
        [INFO] 
        [INFO] --- compiler:3.13.0:testCompile (default-testCompile) @ calculator ---
        [INFO] Recompiling the module because of changed dependency.
        [INFO] 
        [INFO] --- kotlin:2.2.0:test-compile (test-compile) @ calculator ---
        [INFO] 
        [INFO] --- surefire:2.22.2:test (default-test) @ calculator ---
        [INFO] 
        [INFO] -------------------------------------------------------
        [INFO]  T E S T S
        [INFO] -------------------------------------------------------
        [INFO] Running ProductTest
        [INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.014 s - in SumTest
        [INFO] Running SumTest
        [ERROR] Tests run: 2, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 0.015 s <<< FAILURE! - in SumTest
        [ERROR] testNull  Time elapsed: 0.003 s  <<< ERROR!
        java.lang.NullPointerException
                at SumTest.testNull(SumTest.kt:13)

        [INFO] 
        [INFO] Results:
        [INFO] 
        [ERROR] Errors: 
        [ERROR]   SumTest.testNull:13 » NullPointer
        [INFO] 
        [ERROR] Tests run: 2, Failures: 0, Errors: 1, Skipped: 0
        [INFO] 
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD FAILURE
        [INFO] ------------------------------------------------------------------------
        [INFO] Total time:  2.396 s
        [INFO] Finished at: 2025-11-04T09:51:15+01:00
        [INFO] ------------------------------------------------------------------------
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:2.22.2:test (default-test) on project calculator: There are test failures.
        [ERROR] 
        [ERROR] Please refer to /workspace/calculator/target/surefire-reports for the individual test results.
        [ERROR] Please refer to dump files (if any exist) [date].dump, [date]-jvmRun[N].dump and [date].dumpstream.
        [ERROR] -> [Help 1]
        [ERROR] 
        [ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.
        [ERROR] Re-run Maven using the -X switch to enable full debug logging.
        [ERROR] 
        [ERROR] For more information about the errors and possible solutions, please read the following articles:
        [ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/MojoFailureException
    """.trimIndent()

val passingMavenOutput = """
        [INFO] Scanning for projects...
        [INFO] 
        [INFO] -----------------------< org.example:calculator >-----------------------
        [INFO] Building calculator 1.0-SNAPSHOT
        [INFO]   from pom.xml
        [INFO] --------------------------------[ jar ]---------------------------------
        [INFO] 
        [INFO] --- resources:3.3.1:resources (default-resources) @ calculator ---
        [INFO] Copying 0 resource from src/main/resources to target/classes
        [INFO] 
        [INFO] --- compiler:3.13.0:compile (default-compile) @ calculator ---
        [INFO] Nothing to compile - all classes are up to date.
        [INFO] 
        [INFO] --- kotlin:2.2.0:compile (compile) @ calculator ---
        [INFO] 
        [INFO] --- resources:3.3.1:testResources (default-testResources) @ calculator ---
        [INFO] Copying 0 resource from src/test/resources to target/test-classes
        [INFO] 
        [INFO] --- compiler:3.13.0:testCompile (default-testCompile) @ calculator ---
        [INFO] Recompiling the module because of changed dependency.
        [INFO] 
        [INFO] --- kotlin:2.2.0:test-compile (test-compile) @ calculator ---
        [INFO] 
        [INFO] --- surefire:2.22.2:test (default-test) @ calculator ---
        [INFO] 
        [INFO] -------------------------------------------------------
        [INFO]  T E S T S
        [INFO] -------------------------------------------------------
        [INFO] Running SumTest
        [INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.014 s - in SumTest
        [INFO] 
        [INFO] Results:
        [INFO] 
        [INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
        [INFO] 
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD SUCCESS
        [INFO] ------------------------------------------------------------------------
        [INFO] Total time:  2.408 s
        [INFO] Finished at: 2025-11-04T10:01:06+01:00
        [INFO] ------------------------------------------------------------------------
    """.trimIndent()

val mavenTestOutputWithEscapeCodes = """
        [[1;32mINFO[0;39m] [1;32mBUILD SUCCESS[0;39m
        [[1;32mINFO[0;39m] [1;32mTests run: 124, Failures: 0, Errors: 0, Skipped: 0[0;39m
    """.trimIndent()

val noTestsRanMavenOutput = """
        [INFO] Scanning for projects...
        [INFO] 
        [INFO] -----------------------< org.example:calculator >-----------------------
        [INFO] Building calculator 1.0-SNAPSHOT
        [INFO]   from pom.xml
        [INFO] --------------------------------[ jar ]---------------------------------
        [INFO] 
        [INFO] --- resources:3.3.1:resources (default-resources) @ calculator ---
        [INFO] Copying 0 resource from src/main/resources to target/classes
        [INFO] 
        [INFO] --- compiler:3.13.0:compile (default-compile) @ calculator ---
        [INFO] Nothing to compile - all classes are up to date.
        [INFO] 
        [INFO] --- kotlin:2.2.0:compile (compile) @ calculator ---
        [INFO] 
        [INFO] --- resources:3.3.1:testResources (default-testResources) @ calculator ---
        [INFO] Copying 0 resource from src/test/resources to target/test-classes
        [INFO] 
        [INFO] --- compiler:3.13.0:testCompile (default-testCompile) @ calculator ---
        [INFO] Recompiling the module because of changed dependency.
        [INFO] 
        [INFO] --- kotlin:2.2.0:test-compile (test-compile) @ calculator ---
        [INFO] 
        [INFO] --- surefire:2.22.2:test (default-test) @ calculator ---
        [INFO] 
        [INFO] -------------------------------------------------------
        [INFO]  T E S T S
        [INFO] -------------------------------------------------------
        [INFO] 
        [INFO] Results:
        [INFO] 
        [INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
        [INFO] 
        [INFO] ------------------------------------------------------------------------
        [INFO] BUILD FAILURE
        [INFO] ------------------------------------------------------------------------
        [INFO] Total time:  2.363 s
        [INFO] Finished at: 2025-11-04T10:12:11+01:00
        [INFO] ------------------------------------------------------------------------
        [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:2.22.2:test (default-test) on project calculator: No tests were executed!  (Set -DfailIfNoTests=false to ignore this error.) -> [Help 1]
        [ERROR] 
        [ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.
        [ERROR] Re-run Maven using the -X switch to enable full debug logging.
        [ERROR] 
        [ERROR] For more information about the errors and possible solutions, please read the following articles:
        [ERROR] [Help 1] http://cwiki.apache.org/confluence/display/MAVEN/MojoFailureException
    """.trimIndent()

val uncompilableGradleOutput = """
        
        > Task :compileTestKotlin FAILED
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:27:45 Unresolved reference 'chonker'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:29:37 Unresolved reference 'isEqualTo'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:30:20 Cannot infer type for type parameter 'V'. Specify it explicitly.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:30:39 Unresolved reference 'type'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:30:45 Unresolved reference 'isNotNull'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:31:20 Cannot infer type for type parameter 'V'. Specify it explicitly.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:31:39 Unresolved reference 'type'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:31:46 Unresolved reference 'name'.
        e: file:///workspace/spring-petclinic-kotlin/src/test/kotlin/org/springframework/samples/petclinic/owner/OwnerRepositoryTest.kt:31:52 Unresolved reference 'isEqualTo'.

        FAILURE: Build failed with an exception.

        * What went wrong:
        Execution failed for task ':compileTestKotlin'.
        > A failure occurred while executing org.jetbrains.kotlin.compilerRunner.GradleCompilerRunnerWithWorkers${'$'}GradleKotlinCompilerWorkAction
           > Compilation error. See log for more details

        * Try:
        > Run with --stacktrace option to get the stack trace.
        > Run with --info or --debug option to get more log output.
        > Run with --scan to get full insights.
        > Get more help at https://help.gradle.org.

        BUILD FAILED in 701ms
        5 actionable tasks: 1 executed, 4 up-to-date
    """.trimIndent()

val failingGradleOutput = """
        OpenJDK 64-Bit Server VM warning: Sharing is only supported for boot loader classes because bootstrap classpath has been appended

        > Task :test
        
        OwnerRepositoryTest > shouldFindSingleOwnerWithPet() FAILED
            org.opentest4j.AssertionFailedError at OwnerRepositoryTest.kt:29
        
        2025-11-04T10:54:07.897+01:00  INFO 5074 --- [ionShutdownHook] j.LocalContainerEntityManagerFactoryBean : Closing JPA EntityManagerFactory for persistence unit 'default'
        2025-11-04T10:54:07.905+01:00  INFO 5074 --- [ionShutdownHook] j.LocalContainerEntityManagerFactoryBean : Closing JPA EntityManagerFactory for persistence unit 'default'
        2025-11-04T10:54:07.905+01:00  INFO 5074 --- [ionShutdownHook] com.zaxxer.hikari.HikariDataSource       : HikariPool-1 - Shutdown initiated...
        2025-11-04T10:54:07.905+01:00  INFO 5074 --- [ionShutdownHook] com.zaxxer.hikari.HikariDataSource       : HikariPool-1 - Shutdown completed.
        
        > Task :test FAILED
        
        41 tests completed, 1 failed
        
        FAILURE: Build failed with an exception.
        
        * What went wrong:
        Execution failed for task ':test'.
        > There were failing tests. See the report at: file:///workspace/spring-petclinic-kotlin/build/reports/tests/test/index.html
        
        * Try:
        > Run with --scan to get full insights.
        
        BUILD FAILED in 4s
        6 actionable tasks: 1 executed, 5 up-to-date
    """

val passingGradleOutput = """
        > Task :app:test

        Gradle Test Executor 1 started executing tests.
        
        Gradle Test Run :app:test -- PASSED
        
        MyServiceTest > shouldReturnValidResult PASSED
        MyServiceTest > shouldHandleInvalidInput PASSED
        MyServiceTest > shouldThrowExceptionWhenNullInput PASSED
        
        com.example.util.MathUtilsTest > testAdd PASSED
        com.example.util.MathUtilsTest > testSubtract PASSED
        com.example.util.MathUtilsTest > testMultiply PASSED
        
        BUILD SUCCESSFUL in 8s
        3 actionable tasks: 3 executed
    """.trimIndent()

val noTestsRanGradleOutput = """
        [Incubating] Problems report is available at: file:///workspace/spring-petclinic-kotlin/build/reports/problems/problems-report.html

        FAILURE: Build failed with an exception.
        
        * What went wrong:
        Task 'testChonk' not found in root project 'spring-petclinic-kotlin'.
        
        * Try:
        > Run gradlew tasks to get a list of available tasks.
        > For more on name expansion, please refer to https://docs.gradle.org/8.11/userguide/command_line_interface.html#sec:name_abbreviation in the Gradle documentation.
        > Run with --stacktrace option to get the stack trace.
        > Run with --info or --debug option to get more log output.
        > Run with --scan to get full insights.
        > Get more help at https://help.gradle.org.
        
        BUILD FAILED in 267ms
    """.trimIndent()


val cowLanguageOutput = "Cow language tests: 5 Moo, 2 Cows, 1 Milk"

val passingPytestOutput = """
    ============================= test session starts ==============================
    platform darwin -- Python 3.10.16, pytest-8.4.2, pluggy-1.6.0
    rootdir: /workspace/pynguin
    configfile: pyproject.toml
    testpaths: tests
    plugins: hypothesis-6.141.0, mock-3.15.1, anyio-4.11.0, xdist-3.8.0, cov-6.3.0, Faker-37.8.0, sugar-1.1.1, picked-0.5.1
    collected 3936 items

    tests/analyses/test_constants.py .............                           [  0%]
    tests/analyses/test_initialpopulationseeding.py ........................ [  0%]
    .........                                                                [  1%]
    tests/analyses/test_module.py .......................................... [  2%]
    ...................................                                      [  3%]
    tests/analyses/test_modulecomplexity.py ............                     [  3%]
    tests/analyses/test_seeding.py ...                                       [  3%]
    tests/analyses/test_staticconstantseeding.py ......                      [  3%]
    tests/analyses/test_string_subtype_inference.py ........................ [  4%]
    .....                                                                    [  4%]
    tests/analyses/test_string_subtypes.py ..............                    [  4%]
    tests/analyses/test_syntaxtree.py ...................................... [  5%]
    ...........                                                              [  5%]
    tests/analyses/test_type_inference.py ......                             [  6%]
    tests/analyses/test_typesystem.py ...................................... [  7%]
    ........................................................................ [  8%]
    ........................................................................ [ 10%]
    .......................x................................................ [ 12%]
    ......................                                                   [ 13%]
    tests/analyses/test_typesystem_string_subtypes.py .............          [ 13%]
    tests/assertion/mutation_analysis/operators/test_arithmetic.py ......... [ 13%]
    ...                                                                      [ 13%]
    tests/assertion/mutation_analysis/operators/test_decorator.py ...        [ 13%]
    tests/assertion/mutation_analysis/operators/test_exception.py .....      [ 13%]
    tests/assertion/mutation_analysis/operators/test_inheritance.py ........ [ 14%]
    ....                                                                     [ 14%]
    tests/assertion/mutation_analysis/operators/test_logical.py ............ [ 14%]
    ........                                                                 [ 14%]
    tests/assertion/mutation_analysis/operators/test_loop.py .......         [ 14%]
    tests/assertion/mutation_analysis/operators/test_misc.py ............... [ 15%]
    .                                                                        [ 15%]
    tests/assertion/mutation_analysis/test_controller.py ........            [ 15%]
    tests/assertion/mutation_analysis/test_mutators.py ....                  [ 15%]
    tests/assertion/mutation_analysis/test_strategies.py ........            [ 15%]
    tests/assertion/test_assertion.py .............................          [ 16%]
    tests/assertion/test_assertion_generation_integration.py ...........     [ 16%]
    tests/assertion/test_assertion_to_ast.py ..............                  [ 17%]
    tests/assertion/test_assertion_trace.py ..........                       [ 17%]
    tests/assertion/test_assertiongenerator.py ....                          [ 17%]
    tests/assertion/test_assertiontraceobserver.py ....                      [ 17%]
    tests/assertion/test_llmassertiongenerator.py .......                    [ 17%]
    tests/ga/algorithms/test_archive.py .................................... [ 18%]
    .                                                                        [ 18%]
    tests/ga/algorithms/test_dynamosaalgorithm.py ....                       [ 18%]
    tests/ga/algorithms/test_generationalgorithm.py ..                       [ 19%]
    tests/ga/algorithms/test_integration_mosaalgorithm.py .................. [ 19%]
    ......                                                                   [ 19%]
    tests/ga/algorithms/test_integration_varioussearchalgorithms.py ........ [ 19%]
    ................................................................         [ 21%]
    tests/ga/algorithms/test_llmosalgorithm.py ..........                    [ 21%]
    tests/ga/algorithms/test_mioalgorithm.py ...                             [ 21%]
    tests/ga/algorithms/test_mosaalgorithm.py .....                          [ 21%]
    tests/ga/algorithms/test_randomalgorithm.py ........                     [ 22%]
    tests/ga/operators/crossover/test_singlepointrelativecrossover.py ..     [ 22%]
    tests/ga/operators/ranking/test_rankingfunction.py .......               [ 22%]
    tests/ga/operators/selection/test_randomselection.py .                   [ 22%]
    tests/ga/operators/selection/test_rankselection.py .                     [ 22%]
    tests/ga/operators/selection/test_selection.py ..                        [ 22%]
    tests/ga/operators/selection/test_tournamentselection.py .               [ 22%]
    tests/ga/operators/test_dominancecomparator.py .....                     [ 22%]
    tests/ga/operators/test_preferencesortingcomparator.py ..                [ 22%]
    tests/ga/stoppingconditions/test_coverageplateaustoppingcondition.py ... [ 22%]
    ...                                                                      [ 22%]
    tests/ga/stoppingconditions/test_maxcoveragestoppingcondition.py ......  [ 22%]
    tests/ga/stoppingconditions/test_maxiterationsstoppingcondition.py ..... [ 23%]
                                                                             [ 23%]
    tests/ga/stoppingconditions/test_maxmemorystoppingcondition.py .....     [ 23%]
    tests/ga/stoppingconditions/test_maxstatementstoppingcondition.py ...... [ 23%]
                                                                             [ 23%]
    tests/ga/stoppingconditions/test_maxtestsstoppingcondition.py ...        [ 23%]
    tests/ga/stoppingconditions/test_maxtimestoppingcondition.py ....        [ 23%]
    tests/ga/stoppingconditions/test_minimumcoverageplateaustoppingcondition.py . [ 23%]
    .......                                                                  [ 23%]
    tests/ga/stoppingconditions/test_stoppingcondition.py ..                 [ 23%]
    tests/ga/test_chromosome.py ...                                          [ 23%]
    tests/ga/test_chromosomefactory.py .....                                 [ 23%]
    tests/ga/test_computations.py ...............................            [ 24%]
    tests/ga/test_computations_cache.py ................                     [ 25%]
    tests/ga/test_computations_fitness_utilities.py ........................ [ 25%]
    ......                                                                   [ 25%]
    tests/ga/test_coveragegoals.py .................................         [ 26%]
    tests/ga/test_generationalgorithmfactory.py .............                [ 27%]
    tests/ga/test_generator.py ..........                                    [ 27%]
    tests/ga/test_llmtestsuitechromosomefactory.py .........                 [ 27%]
    tests/ga/test_postprocess.py ........................................... [ 28%]
    ..............................                                           [ 29%]
    tests/ga/test_testcasechromosome.py .................................... [ 30%]
    .                                                                        [ 30%]
    tests/ga/test_testcasefactory.py ..                                      [ 30%]
    tests/ga/test_testsuitechromosome.py ....................                [ 30%]
    tests/instrumentation/test_adapters.py ................................. [ 31%]
    ...........................................................              [ 33%]
    tests/instrumentation/test_ast_info.py ................................. [ 34%]
    ....                                                                     [ 34%]
    tests/instrumentation/test_cfg.py ......                                 [ 34%]
    tests/instrumentation/test_controldependencegraph.py ................... [ 34%]
    ...............                                                          [ 35%]
    tests/instrumentation/test_machinery.py ....                             [ 35%]
    tests/instrumentation/test_programgraph.py ............                  [ 35%]
    tests/instrumentation/test_tracer.py ................................... [ 36%]
    ........................................................................ [ 38%]
    ..................................                                       [ 39%]
    tests/instrumentation/test_version.py .................................. [ 40%]
    ........................................................................ [ 41%]
    ........................................................................ [ 43%]
    ........................................................................ [ 45%]
    ........................................................................ [ 47%]
    ........................................................................ [ 49%]
    ........................................................................ [ 51%]
    ........................................................................ [ 52%]
    ........................................................................ [ 54%]
    ........................................................................ [ 56%]
    ...............                                                          [ 56%]
    tests/large_language_model/helpers/test_testcasereferencecopier.py ..... [ 57%]
    ...                                                                      [ 57%]
    tests/large_language_model/parsing/test_astscoping.py .................. [ 57%]
    ......                                                                   [ 57%]
    tests/large_language_model/parsing/test_helpers.py ..................... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/parsing/test_type_str_parser.py .........     [ 58%]
    tests/large_language_model/prompts/test_assertiongenerationprompt.py ... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/prompts/test_testcasegenerationprompt.py ...  [ 58%]
    tests/large_language_model/prompts/test_uncovered_targets_prompt.py ...  [ 58%]
    tests/large_language_model/test_caching.py .......                       [ 58%]
    tests/large_language_model/test_llm_caching.py .....                     [ 59%]
    tests/large_language_model/test_llm_deserializer.py .................... [ 59%]
    .............                                                            [ 59%]
    tests/large_language_model/test_llmagent.py ......                       [ 60%]
    tests/large_language_model/test_llmagent_extended.py .................   [ 60%]
    tests/large_language_model/test_llmtestcasehandler.py ......             [ 60%]
    tests/large_language_model/test_llmtestcasehandler_coverage.py ..        [ 60%]
    tests/large_language_model/test_rewriter.py ...................          [ 61%]
    tests/master_worker/test_client.py ..........                            [ 61%]
    tests/master_worker/test_master.py .......                               [ 61%]
    tests/master_worker/test_worker.py .........                             [ 61%]
    tests/slicer/test_assertionslicer.py .............                       [ 62%]
    tests/slicer/test_dependencies.py .........                              [ 62%]
    tests/slicer/test_expected_failures.py ......                            [ 62%]
    tests/slicer/test_language_features.py ............                      [ 62%]
    tests/slicer/test_statementslicer.py ......                              [ 62%]
    tests/test___main__.py .                                                 [ 63%]
    tests/test_cli.py ..............................                         [ 63%]
    tests/test_generator.py ...........................                      [ 64%]
    tests/testcase/execution/test_executedinstruction.py .                   [ 64%]
    tests/testcase/execution/test_executioncontext.py ...                    [ 64%]
    tests/testcase/execution/test_executionresult.py .........               [ 64%]
    tests/testcase/execution/test_executiontrace.py ...                      [ 64%]
    tests/testcase/execution/test_moduleprovider.py ..........               [ 65%]
    tests/testcase/execution/test_outputsuppression.py ............          [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor.py ......       [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_differential.py . [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_integration.py s [ 65%]
    s                                                                        [ 65%]
    tests/testcase/execution/test_testcaseexecutor_integration.py .......... [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_typetracing.py .........                   [ 66%]
    tests/testcase/export/test_export.py ............................        [ 66%]
    tests/testcase/statements/test_assignmentstatement.py ...............    [ 67%]
    tests/testcase/statements/test_collectionstatements.py .........         [ 67%]
    tests/testcase/statements/test_fieldstatement.py ................        [ 67%]
    tests/testcase/statements/test_parameterizedstatements.py .............. [ 68%]
    ...........................                                              [ 68%]
    tests/testcase/statements/test_primitivestatements.py .................. [ 69%]
    ........................................................................ [ 71%]
    ........................................................................ [ 73%]
    ...................                                                      [ 73%]
    tests/testcase/test_ast_assign_statement.py ................             [ 73%]
    tests/testcase/test_benchmark.py ...                                     [ 73%]
    tests/testcase/test_defaulttestcase.py ................................. [ 74%]
    .............                                                            [ 75%]
    tests/testcase/test_llmlocalsearch.py ....                               [ 75%]
    tests/testcase/test_localsearch.py ..................................... [ 76%]
    ........................................................................ [ 78%]
    .................................                                        [ 78%]
    tests/testcase/test_localsearchtimer.py ...                              [ 78%]
    tests/testcase/test_statement_to_ast.py ................................ [ 79%]
    .....................                                                    [ 80%]
    tests/testcase/test_testcase_integration.py ...........                  [ 80%]
    tests/testcase/test_testcase_to_ast_integration.py ........              [ 80%]
    tests/testcase/test_testfactory.py ..................................... [ 81%]
    ................................................                         [ 82%]
    tests/testcase/variable/test_variablereference.py ...................... [ 83%]
    ...................                                                      [ 83%]
    tests/utils/generic/test_genericaccessibleobject.py .................... [ 84%]
    ...........                                                              [ 84%]
    tests/utils/pynguinml/test_ml_parsing_utils.py ......................... [ 85%]
    ...........................................                              [ 86%]
    tests/utils/pynguinml/test_ml_testfactory_utils.py ..........            [ 86%]
    tests/utils/pynguinml/test_ml_testing_resources.py ..................... [ 87%]
    .                                                                        [ 87%]
    tests/utils/pynguinml/test_mlparameter.py ...........                    [ 87%]
    tests/utils/pynguinml/test_np_rng.py .                                   [ 87%]
    tests/utils/pynguinml/test_pynguinml_integration.py s                    [ 87%]
    tests/utils/stats/test_outputvariablefactory.py ...................      [ 88%]
    tests/utils/stats/test_runtimevariable.py ..                             [ 88%]
    tests/utils/stats/test_searchstatistics.py .........x...                 [ 88%]
    tests/utils/stats/test_statistics.py .                                   [ 88%]
    tests/utils/stats/test_statisticsbackend.py ...                          [ 88%]
    tests/utils/test_atomicinteger.py ...                                    [ 88%]
    tests/utils/test_collection_utils.py .                                   [ 88%]
    tests/utils/test_configuration_writer.py ...............                 [ 89%]
    tests/utils/test_controlflowdistance.py ..................               [ 89%]
    tests/utils/test_exceptions.py ......                                    [ 89%]
    tests/utils/test_execution_recorder.py ....                              [ 89%]
    tests/utils/test_fandango_faker_utils.py ..                              [ 89%]
    tests/utils/test_fs_isolation.py ....................................... [ 90%]
    ...........                                                              [ 91%]
    tests/utils/test_llm.py .                                                [ 91%]
    tests/utils/test_logging_utils.py ......                                 [ 91%]
    tests/utils/test_mirror.py .                                             [ 91%]
    tests/utils/test_mutation_utils.py ..                                    [ 91%]
    tests/utils/test_namingscope.py ..........................               [ 92%]
    tests/utils/test_orderedset.py ......................................... [ 93%]
    ......................                                                   [ 93%]
    tests/utils/test_randomness.py ......................                    [ 94%]
    tests/utils/test_report.py ..........                                    [ 94%]
    tests/utils/test_string_subtype_integration.py .                         [ 94%]
    tests/utils/test_type_utils.py ......................................... [ 95%]
    .....................................................                    [ 96%]
    tests/utils/test_typeevalpy_integration.py ......                        [ 97%]
    tests/utils/test_typeevalpy_json_schema.py ....................          [ 97%]
    tests/utils/test_typetracing.py ........................................ [ 98%]
    ..........................................................               [100%]

    ================= 3931 passed, 3 skipped, 2 xfailed in 29.39s ==================

""".trimIndent()

val errorPytestOutput = """
    ============================= test session starts ==============================
    platform darwin -- Python 3.10.16, pytest-8.4.2, pluggy-1.6.0
    rootdir: /workspace/pynguin
    configfile: pyproject.toml
    testpaths: tests
    plugins: hypothesis-6.141.0, mock-3.15.1, anyio-4.11.0, cov-6.3.0, Faker-37.8.0, sugar-1.1.1, picked-0.5.1
    collected 3882 items

    tests/analyses/test_constants.py .............                           [  0%]
    tests/analyses/test_initialpopulationseeding.py ........................ [  0%]
    .........                                                                [  1%]
    tests/analyses/test_module.py .......................................... [  2%]
    ...................................                                      [  3%]
    tests/analyses/test_modulecomplexity.py ............                     [  3%]
    tests/analyses/test_seeding.py ...                                       [  3%]
    tests/analyses/test_staticconstantseeding.py ......                      [  3%]
    tests/analyses/test_string_subtypes.py ..............                    [  4%]
    tests/analyses/test_syntaxtree.py ...................................... [  5%]
    ...........                                                              [  5%]
    tests/analyses/test_type_inference.py ......                             [  5%]
    tests/analyses/test_typesystem.py ...................................... [  6%]
    ........................................................................ [  8%]
    ........................................................................ [ 10%]
    .......................x................................................ [ 12%]
    ......................                                                   [ 12%]
    tests/analyses/test_typesystem_string_subtypes.py .............          [ 12%]
    tests/assertion/mutation_analysis/operators/test_arithmetic.py ......... [ 13%]
    ...                                                                      [ 13%]
    tests/assertion/mutation_analysis/operators/test_decorator.py ...        [ 13%]
    tests/assertion/mutation_analysis/operators/test_exception.py .....      [ 13%]
    tests/assertion/mutation_analysis/operators/test_inheritance.py ........ [ 13%]
    ....                                                                     [ 13%]
    tests/assertion/mutation_analysis/operators/test_logical.py ............ [ 14%]
    ........                                                                 [ 14%]
    tests/assertion/mutation_analysis/operators/test_loop.py .......         [ 14%]
    tests/assertion/mutation_analysis/operators/test_misc.py ............... [ 14%]
    .                                                                        [ 14%]
    tests/assertion/mutation_analysis/test_controller.py ........            [ 15%]
    tests/assertion/mutation_analysis/test_mutators.py ....                  [ 15%]
    tests/assertion/mutation_analysis/test_strategies.py ........            [ 15%]
    tests/assertion/test_assertion.py .............................          [ 16%]
    tests/assertion/test_assertion_generation_integration.py ...........     [ 16%]
    tests/assertion/test_assertion_to_ast.py ..............                  [ 16%]
    tests/assertion/test_assertion_trace.py ..........                       [ 17%]
    tests/assertion/test_assertiongenerator.py ....                          [ 17%]
    tests/assertion/test_assertiontraceobserver.py ..                        [ 17%]
    tests/assertion/test_llmassertiongenerator.py .......                    [ 17%]
    tests/ga/algorithms/test_archive.py .................................... [ 18%]
    .                                                                        [ 18%]
    tests/ga/algorithms/test_dynamosaalgorithm.py ....                       [ 18%]
    tests/ga/algorithms/test_generationalgorithm.py ..                       [ 18%]
    tests/ga/algorithms/test_integration_mosaalgorithm.py .................. [ 18%]
    ......                                                                   [ 19%]
    tests/ga/algorithms/test_integration_varioussearchalgorithms.py ........ [ 19%]
    ................................................................         [ 20%]
    tests/ga/algorithms/test_llmosalgorithm.py ..........                    [ 21%]
    tests/ga/algorithms/test_mioalgorithm.py ...                             [ 21%]
    tests/ga/algorithms/test_mosaalgorithm.py .....                          [ 21%]
    tests/ga/algorithms/test_randomalgorithm.py ........                     [ 21%]
    tests/ga/operators/crossover/test_singlepointrelativecrossover.py ..     [ 21%]
    tests/ga/operators/ranking/test_rankingfunction.py .......               [ 21%]
    tests/ga/operators/selection/test_randomselection.py .                   [ 21%]
    tests/ga/operators/selection/test_rankselection.py .                     [ 21%]
    tests/ga/operators/selection/test_selection.py ..                        [ 21%]
    tests/ga/operators/selection/test_tournamentselection.py .               [ 21%]
    tests/ga/operators/test_dominancecomparator.py .....                     [ 22%]
    tests/ga/operators/test_preferencesortingcomparator.py ..                [ 22%]
    tests/ga/stoppingconditions/test_coverageplateaustoppingcondition.py ... [ 22%]
    ...                                                                      [ 22%]
    tests/ga/stoppingconditions/test_maxcoveragestoppingcondition.py ......  [ 22%]
    tests/ga/stoppingconditions/test_maxiterationsstoppingcondition.py ..... [ 22%]
                                                                             [ 22%]
    tests/ga/stoppingconditions/test_maxmemorystoppingcondition.py .....     [ 22%]
    tests/ga/stoppingconditions/test_maxstatementstoppingcondition.py ...... [ 22%]
                                                                             [ 22%]
    tests/ga/stoppingconditions/test_maxtestsstoppingcondition.py ...        [ 22%]
    tests/ga/stoppingconditions/test_maxtimestoppingcondition.py ....        [ 23%]
    tests/ga/stoppingconditions/test_minimumcoverageplateaustoppingcondition.py . [ 23%]
    .......                                                                  [ 23%]
    tests/ga/stoppingconditions/test_stoppingcondition.py ..                 [ 23%]
    tests/ga/test_chromosome.py ...                                          [ 23%]
    tests/ga/test_chromosomefactory.py .....                                 [ 23%]
    tests/ga/test_computations.py ...............................            [ 24%]
    tests/ga/test_computations_cache.py ................                     [ 24%]
    tests/ga/test_computations_fitness_utilities.py ........................ [ 25%]
    ......                                                                   [ 25%]
    tests/ga/test_coveragegoals.py .................................         [ 26%]
    tests/ga/test_generationalgorithmfactory.py .............                [ 26%]
    tests/ga/test_generator.py ..........                                    [ 26%]
    tests/ga/test_llmtestsuitechromosomefactory.py .........                 [ 27%]
    tests/ga/test_postprocess.py ........................................... [ 28%]
    ..........................                                               [ 28%]
    tests/ga/test_testcasechromosome.py .................................... [ 29%]
    .                                                                        [ 29%]
    tests/ga/test_testcasefactory.py ..                                      [ 29%]
    tests/ga/test_testsuitechromosome.py ....................                [ 30%]
    tests/instrumentation/test_adapters.py ................................. [ 31%]
    ...........................................................              [ 32%]
    tests/instrumentation/test_ast_info.py ................................. [ 33%]
    ....                                                                     [ 33%]
    tests/instrumentation/test_cfg.py ......                                 [ 33%]
    tests/instrumentation/test_controldependencegraph.py ................... [ 34%]
    ...............                                                          [ 34%]
    tests/instrumentation/test_machinery.py ....                             [ 34%]
    tests/instrumentation/test_programgraph.py ............                  [ 35%]
    tests/instrumentation/test_tracer.py ................................... [ 36%]
    ........................................................................ [ 37%]
    ..................................                                       [ 38%]
    tests/instrumentation/test_version.py .................................. [ 39%]
    ........................................................................ [ 41%]
    ........................................................................ [ 43%]
    ........................................................................ [ 45%]
    ........................................................................ [ 47%]
    ........................................................................ [ 49%]
    ........................................................................ [ 50%]
    ........................................................................ [ 52%]
    ........................................................................ [ 54%]
    ........................................................................ [ 56%]
    ...............                                                          [ 56%]
    tests/large_language_model/helpers/test_testcasereferencecopier.py ..... [ 56%]
    ...                                                                      [ 57%]
    tests/large_language_model/parsing/test_astscoping.py .................. [ 57%]
    ......                                                                   [ 57%]
    tests/large_language_model/parsing/test_helpers.py ..................... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/parsing/test_type_str_parser.py ......        [ 58%]
    tests/large_language_model/prompts/test_assertiongenerationprompt.py ... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/prompts/test_testcasegenerationprompt.py ...  [ 58%]
    tests/large_language_model/prompts/test_uncovered_targets_prompt.py ...  [ 58%]
    tests/large_language_model/test_caching.py .......                       [ 58%]
    tests/large_language_model/test_llm_caching.py .....                     [ 58%]
    tests/large_language_model/test_llm_deserializer.py .................... [ 59%]
    .............                                                            [ 59%]
    tests/large_language_model/test_llmagent.py ..FF..                       [ 59%]
    tests/large_language_model/test_llmagent_extended.py .................   [ 60%]
    tests/large_language_model/test_llmtestcasehandler.py ......             [ 60%]
    tests/large_language_model/test_llmtestcasehandler_coverage.py ..        [ 60%]
    tests/large_language_model/test_rewriter.py ...................          [ 61%]
    tests/master_worker/test_client.py ..........                            [ 61%]
    tests/master_worker/test_master.py .......                               [ 61%]
    tests/master_worker/test_worker.py .........                             [ 61%]
    tests/slicer/test_assertionslicer.py .............                       [ 62%]
    tests/slicer/test_dependencies.py .........                              [ 62%]
    tests/slicer/test_expected_failures.py ......                            [ 62%]
    tests/slicer/test_language_features.py ............                      [ 62%]
    tests/slicer/test_statementslicer.py ......                              [ 62%]
    tests/test___main__.py .                                                 [ 62%]
    tests/test_cli.py ..............................                         [ 63%]
    tests/test_generator.py ...........................                      [ 64%]
    tests/testcase/execution/test_executedinstruction.py .                   [ 64%]
    tests/testcase/execution/test_executioncontext.py ...                    [ 64%]
    tests/testcase/execution/test_executionresult.py .........               [ 64%]
    tests/testcase/execution/test_executiontrace.py ...                      [ 64%]
    tests/testcase/execution/test_moduleprovider.py ..........               [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor.py ......       [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_differential.py . [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_integration.py s [ 65%]
    s                                                                        [ 65%]
    tests/testcase/execution/test_testcaseexecutor_integration.py .......... [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_typetracing.py .........                   [ 65%]
    tests/testcase/export/test_export.py ...........................         [ 66%]
    tests/testcase/statements/test_assignmentstatement.py ...............    [ 66%]
    tests/testcase/statements/test_collectionstatements.py .........         [ 67%]
    tests/testcase/statements/test_fieldstatement.py ................        [ 67%]
    tests/testcase/statements/test_parameterizedstatements.py .............. [ 67%]
    ...........................                                              [ 68%]
    tests/testcase/statements/test_primitivestatements.py .................. [ 69%]
    ........................................................................ [ 70%]
    ........................................................................ [ 72%]
    ...................                                                      [ 73%]
    tests/testcase/test_ast_assign_statement.py ................             [ 73%]
    tests/testcase/test_benchmark.py ...                                     [ 73%]
    tests/testcase/test_defaulttestcase.py ................................. [ 74%]
    .............                                                            [ 74%]
    tests/testcase/test_llmlocalsearch.py ....                               [ 74%]
    tests/testcase/test_localsearch.py ..................................... [ 75%]
    ........................................................................ [ 77%]
    .................................                                        [ 78%]
    tests/testcase/test_localsearchtimer.py ...                              [ 78%]
    tests/testcase/test_statement_to_ast.py ................................ [ 79%]
    .....................                                                    [ 80%]
    tests/testcase/test_testcase_integration.py ...........                  [ 80%]
    tests/testcase/test_testcase_to_ast_integration.py .....                 [ 80%]
    tests/testcase/test_testfactory.py ..................................... [ 81%]
    ................................................                         [ 82%]
    tests/testcase/variable/test_variablereference.py ...................... [ 83%]
    ...................                                                      [ 83%]
    tests/utils/generic/test_genericaccessibleobject.py .................... [ 84%]
    ...........                                                              [ 84%]
    tests/utils/pynguinml/test_ml_parsing_utils.py ......................... [ 85%]
    ...........................................                              [ 86%]
    tests/utils/pynguinml/test_ml_testfactory_utils.py ..........            [ 86%]
    tests/utils/pynguinml/test_ml_testing_resources.py ..................... [ 87%]
    .                                                                        [ 87%]
    tests/utils/pynguinml/test_mlparameter.py ...........                    [ 87%]
    tests/utils/pynguinml/test_np_rng.py .                                   [ 87%]
    tests/utils/pynguinml/test_pynguinml_integration.py s                    [ 87%]
    tests/utils/stats/test_outputvariablefactory.py ...................      [ 87%]
    tests/utils/stats/test_runtimevariable.py ..                             [ 87%]
    tests/utils/stats/test_searchstatistics.py .........x...                 [ 88%]
    tests/utils/stats/test_statistics.py .                                   [ 88%]
    tests/utils/stats/test_statisticsbackend.py ...                          [ 88%]
    tests/utils/test_atomicinteger.py ...                                    [ 88%]
    tests/utils/test_collection_utils.py .                                   [ 88%]
    tests/utils/test_configuration_writer.py ...............                 [ 88%]
    tests/utils/test_controlflowdistance.py ..................               [ 89%]
    tests/utils/test_exceptions.py ......                                    [ 89%]
    tests/utils/test_execution_recorder.py ....                              [ 89%]
    tests/utils/test_fandango_faker_utils.py ..                              [ 89%]
    tests/utils/test_fs_isolation.py ....................................... [ 90%]
    ...........                                                              [ 90%]
    tests/utils/test_llm.py .                                                [ 91%]
    tests/utils/test_logging_utils.py ......                                 [ 91%]
    tests/utils/test_mirror.py .                                             [ 91%]
    tests/utils/test_mutation_utils.py ..                                    [ 91%]
    tests/utils/test_namingscope.py ..........................               [ 91%]
    tests/utils/test_orderedset.py ......................................... [ 92%]
    ......................                                                   [ 93%]
    tests/utils/test_randomness.py ......................                    [ 94%]
    tests/utils/test_report.py ..........                                    [ 94%]
    tests/utils/test_string_subtype_integration.py .                         [ 94%]
    tests/utils/test_type_utils.py ......................................... [ 95%]
    .....................................................                    [ 96%]
    tests/utils/test_typeevalpy_integration.py ......                        [ 96%]
    tests/utils/test_typeevalpy_json_schema.py ....................          [ 97%]
    tests/utils/test_typetracing.py ........................................ [ 98%]
    ..........................................................               [100%]

    =================================== FAILURES ===================================
    _________________________ test_require_api_key_missing _________________________

    obj = <module 'pynguin.utils.openai_key_resolver' from '/workspace/pynguin/src/pynguin/utils/openai_key_resolver.py'>
    name = 'load_dotenv', ann = 'pynguin.utils.openai_key_resolver'

        def annotated_getattr(obj: object, name: str, ann: str) -> object:
            try:
    >           obj = getattr(obj, name)
    E           AttributeError: module 'pynguin.utils.openai_key_resolver' has no attribute 'load_dotenv'

    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:90: AttributeError

    The above exception was the direct cause of the following exception:

    monkeypatch = <_pytest.monkeypatch.MonkeyPatch object at 0x139e408e0>

        def test_require_api_key_missing(monkeypatch):
            monkeypatch.delenv("PYNGUIN_OPENAI_API_KEY", raising=False)
            monkeypatch.delenv("OPENAI_API_KEY", raising=False)
            monkeypatch.setattr(config.configuration.large_language_model, "api_key", "")
    >       monkeypatch.setattr("pynguin.utils.openai_key_resolver.load_dotenv", lambda: None)

    tests/large_language_model/test_llmagent.py:44: 
    _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ 
    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:104: in derive_importpath
        annotated_getattr(target, attr, ann=module)
    _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ 

    obj = <module 'pynguin.utils.openai_key_resolver' from '/workspace/pynguin/src/pynguin/utils/openai_key_resolver.py'>
    name = 'load_dotenv', ann = 'pynguin.utils.openai_key_resolver'

        def annotated_getattr(obj: object, name: str, ann: str) -> object:
            try:
                obj = getattr(obj, name)
            except AttributeError as e:
    >           raise AttributeError(
                    f"{type(obj).__name__!r} object at {ann} has no attribute {name!r}"
                ) from e
    E           AttributeError: 'module' object at pynguin.utils.openai_key_resolver has no attribute 'load_dotenv'

    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:92: AttributeError
    ___________________________ test_is_api_key_present ____________________________

    obj = <module 'pynguin.utils.openai_key_resolver' from '/workspace/pynguin/src/pynguin/utils/openai_key_resolver.py'>
    name = 'load_dotenv', ann = 'pynguin.utils.openai_key_resolver'

        def annotated_getattr(obj: object, name: str, ann: str) -> object:
            try:
    >           obj = getattr(obj, name)
    E           AttributeError: module 'pynguin.utils.openai_key_resolver' has no attribute 'load_dotenv'

    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:90: AttributeError

    The above exception was the direct cause of the following exception:

    monkeypatch = <_pytest.monkeypatch.MonkeyPatch object at 0x138f87be0>

        def test_is_api_key_present(monkeypatch):
            # Ensure env is cleared for initial checks
            monkeypatch.delenv("PYNGUIN_OPENAI_API_KEY", raising=False)
            monkeypatch.delenv("OPENAI_API_KEY", raising=False)
    >       monkeypatch.setattr("pynguin.utils.openai_key_resolver.load_dotenv", lambda: None)

    tests/large_language_model/test_llmagent.py:53: 
    _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ 
    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:104: in derive_importpath
        annotated_getattr(target, attr, ann=module)
    _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ _ 

    obj = <module 'pynguin.utils.openai_key_resolver' from '/workspace/pynguin/src/pynguin/utils/openai_key_resolver.py'>
    name = 'load_dotenv', ann = 'pynguin.utils.openai_key_resolver'

        def annotated_getattr(obj: object, name: str, ann: str) -> object:
            try:
                obj = getattr(obj, name)
            except AttributeError as e:
    >           raise AttributeError(
                    f"{type(obj).__name__!r} object at {ann} has no attribute {name!r}"
                ) from e
    E           AttributeError: 'module' object at pynguin.utils.openai_key_resolver has no attribute 'load_dotenv'

    ../../../Library/Caches/pypoetry/virtualenvs/pynguin-test-env-py3.10/lib/python3.10/site-packages/_pytest/monkeypatch.py:92: AttributeError
    =========================== short test summary info ============================
    FAILED tests/large_language_model/test_llmagent.py::test_require_api_key_missing
    FAILED tests/large_language_model/test_llmagent.py::test_is_api_key_present
    ============ 2 failed, 3875 passed, 3 skipped, 2 xfailed in 28.78s =============

""".trimIndent()

val failurePytestOutput = """
    ============================= test session starts ==============================
    platform darwin -- Python 3.10.16, pytest-8.4.2, pluggy-1.6.0
    rootdir: /workspace/pynguin
    configfile: pyproject.toml
    testpaths: tests
    plugins: hypothesis-6.141.0, mock-3.15.1, anyio-4.11.0, xdist-3.8.0, cov-6.3.0, Faker-37.8.0, sugar-1.1.1, picked-0.5.1
    collected 3936 items

    tests/analyses/test_constants.py .............                           [  0%]
    tests/analyses/test_initialpopulationseeding.py ........................ [  0%]
    .........                                                                [  1%]
    tests/analyses/test_module.py .......................................... [  2%]
    ...................................                                      [  3%]
    tests/analyses/test_modulecomplexity.py ............                     [  3%]
    tests/analyses/test_seeding.py ...                                       [  3%]
    tests/analyses/test_staticconstantseeding.py ......                      [  3%]
    tests/analyses/test_string_subtype_inference.py ........................ [  4%]
    .....                                                                    [  4%]
    tests/analyses/test_string_subtypes.py ..............                    [  4%]
    tests/analyses/test_syntaxtree.py ...................................... [  5%]
    ...........                                                              [  5%]
    tests/analyses/test_type_inference.py ......                             [  6%]
    tests/analyses/test_typesystem.py ...................................... [  7%]
    ........................................................................ [  8%]
    ........................................................................ [ 10%]
    .......................x................................................ [ 12%]
    ......................                                                   [ 13%]
    tests/analyses/test_typesystem_string_subtypes.py .............          [ 13%]
    tests/assertion/mutation_analysis/operators/test_arithmetic.py ......... [ 13%]
    ...                                                                      [ 13%]
    tests/assertion/mutation_analysis/operators/test_decorator.py ...        [ 13%]
    tests/assertion/mutation_analysis/operators/test_exception.py .....      [ 13%]
    tests/assertion/mutation_analysis/operators/test_inheritance.py ........ [ 14%]
    ....                                                                     [ 14%]
    tests/assertion/mutation_analysis/operators/test_logical.py ............ [ 14%]
    ........                                                                 [ 14%]
    tests/assertion/mutation_analysis/operators/test_loop.py .......         [ 14%]
    tests/assertion/mutation_analysis/operators/test_misc.py ............... [ 15%]
    .                                                                        [ 15%]
    tests/assertion/mutation_analysis/test_controller.py ........            [ 15%]
    tests/assertion/mutation_analysis/test_mutators.py ....                  [ 15%]
    tests/assertion/mutation_analysis/test_strategies.py ........            [ 15%]
    tests/assertion/test_assertion.py .............................          [ 16%]
    tests/assertion/test_assertion_generation_integration.py ...........     [ 16%]
    tests/assertion/test_assertion_to_ast.py ..............                  [ 17%]
    tests/assertion/test_assertion_trace.py ..........                       [ 17%]
    tests/assertion/test_assertiongenerator.py ....                          [ 17%]
    tests/assertion/test_assertiontraceobserver.py ....                      [ 17%]
    tests/assertion/test_llmassertiongenerator.py .......                    [ 17%]
    tests/ga/algorithms/test_archive.py .................................... [ 18%]
    .                                                                        [ 18%]
    tests/ga/algorithms/test_dynamosaalgorithm.py ....                       [ 18%]
    tests/ga/algorithms/test_generationalgorithm.py ..                       [ 19%]
    tests/ga/algorithms/test_integration_mosaalgorithm.py .................. [ 19%]
    ......                                                                   [ 19%]
    tests/ga/algorithms/test_integration_varioussearchalgorithms.py ........ [ 19%]
    ................................................................         [ 21%]
    tests/ga/algorithms/test_llmosalgorithm.py ..........                    [ 21%]
    tests/ga/algorithms/test_mioalgorithm.py ...                             [ 21%]
    tests/ga/algorithms/test_mosaalgorithm.py .....                          [ 21%]
    tests/ga/algorithms/test_randomalgorithm.py ........                     [ 22%]
    tests/ga/operators/crossover/test_singlepointrelativecrossover.py ..     [ 22%]
    tests/ga/operators/ranking/test_rankingfunction.py .......               [ 22%]
    tests/ga/operators/selection/test_randomselection.py .                   [ 22%]
    tests/ga/operators/selection/test_rankselection.py .                     [ 22%]
    tests/ga/operators/selection/test_selection.py ..                        [ 22%]
    tests/ga/operators/selection/test_tournamentselection.py .               [ 22%]
    tests/ga/operators/test_dominancecomparator.py .....                     [ 22%]
    tests/ga/operators/test_preferencesortingcomparator.py ..                [ 22%]
    tests/ga/stoppingconditions/test_coverageplateaustoppingcondition.py ... [ 22%]
    ...                                                                      [ 22%]
    tests/ga/stoppingconditions/test_maxcoveragestoppingcondition.py ......  [ 22%]
    tests/ga/stoppingconditions/test_maxiterationsstoppingcondition.py ..... [ 23%]
                                                                             [ 23%]
    tests/ga/stoppingconditions/test_maxmemorystoppingcondition.py .....     [ 23%]
    tests/ga/stoppingconditions/test_maxstatementstoppingcondition.py ...... [ 23%]
                                                                             [ 23%]
    tests/ga/stoppingconditions/test_maxtestsstoppingcondition.py ...        [ 23%]
    tests/ga/stoppingconditions/test_maxtimestoppingcondition.py ....        [ 23%]
    tests/ga/stoppingconditions/test_minimumcoverageplateaustoppingcondition.py . [ 23%]
    .......                                                                  [ 23%]
    tests/ga/stoppingconditions/test_stoppingcondition.py ..                 [ 23%]
    tests/ga/test_chromosome.py ...                                          [ 23%]
    tests/ga/test_chromosomefactory.py .....                                 [ 23%]
    tests/ga/test_computations.py ...............................            [ 24%]
    tests/ga/test_computations_cache.py ................                     [ 25%]
    tests/ga/test_computations_fitness_utilities.py ........................ [ 25%]
    ......                                                                   [ 25%]
    tests/ga/test_coveragegoals.py .................................         [ 26%]
    tests/ga/test_generationalgorithmfactory.py .............                [ 27%]
    tests/ga/test_generator.py ..........                                    [ 27%]
    tests/ga/test_llmtestsuitechromosomefactory.py .........                 [ 27%]
    tests/ga/test_postprocess.py ........................................... [ 28%]
    ..............................                                           [ 29%]
    tests/ga/test_testcasechromosome.py .................................... [ 30%]
    .                                                                        [ 30%]
    tests/ga/test_testcasefactory.py ..                                      [ 30%]
    tests/ga/test_testsuitechromosome.py ....................                [ 30%]
    tests/instrumentation/test_adapters.py ................................. [ 31%]
    ...........................................................              [ 33%]
    tests/instrumentation/test_ast_info.py ................................. [ 34%]
    ....                                                                     [ 34%]
    tests/instrumentation/test_cfg.py ......                                 [ 34%]
    tests/instrumentation/test_controldependencegraph.py ................... [ 34%]
    ...............                                                          [ 35%]
    tests/instrumentation/test_machinery.py ....                             [ 35%]
    tests/instrumentation/test_programgraph.py ............                  [ 35%]
    tests/instrumentation/test_tracer.py ................................... [ 36%]
    ........................................................................ [ 38%]
    ..................................                                       [ 39%]
    tests/instrumentation/test_version.py .................................. [ 40%]
    ........................................................................ [ 41%]
    ........................................................................ [ 43%]
    ........................................................................ [ 45%]
    ........................................................................ [ 47%]
    ........................................................................ [ 49%]
    ........................................................................ [ 51%]
    ........................................................................ [ 52%]
    ........................................................................ [ 54%]
    ........................................................................ [ 56%]
    ...............                                                          [ 56%]
    tests/large_language_model/helpers/test_testcasereferencecopier.py ..... [ 57%]
    ...                                                                      [ 57%]
    tests/large_language_model/parsing/test_astscoping.py .................. [ 57%]
    ......                                                                   [ 57%]
    tests/large_language_model/parsing/test_helpers.py ..................... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/parsing/test_type_str_parser.py .........     [ 58%]
    tests/large_language_model/prompts/test_assertiongenerationprompt.py ... [ 58%]
                                                                             [ 58%]
    tests/large_language_model/prompts/test_testcasegenerationprompt.py ...  [ 58%]
    tests/large_language_model/prompts/test_uncovered_targets_prompt.py ...  [ 58%]
    tests/large_language_model/test_caching.py .......                       [ 58%]
    tests/large_language_model/test_llm_caching.py .....                     [ 59%]
    tests/large_language_model/test_llm_deserializer.py .................... [ 59%]
    .............                                                            [ 59%]
    tests/large_language_model/test_llmagent.py ......                       [ 60%]
    tests/large_language_model/test_llmagent_extended.py .................   [ 60%]
    tests/large_language_model/test_llmtestcasehandler.py ......             [ 60%]
    tests/large_language_model/test_llmtestcasehandler_coverage.py ..        [ 60%]
    tests/large_language_model/test_rewriter.py ...................          [ 61%]
    tests/master_worker/test_client.py ..........                            [ 61%]
    tests/master_worker/test_master.py .......                               [ 61%]
    tests/master_worker/test_worker.py .........                             [ 61%]
    tests/slicer/test_assertionslicer.py .............                       [ 62%]
    tests/slicer/test_dependencies.py .........                              [ 62%]
    tests/slicer/test_expected_failures.py ......                            [ 62%]
    tests/slicer/test_language_features.py ............                      [ 62%]
    tests/slicer/test_statementslicer.py ......                              [ 62%]
    tests/test___main__.py .                                                 [ 63%]
    tests/test_cli.py ..............................                         [ 63%]
    tests/test_generator.py ...........................                      [ 64%]
    tests/testcase/execution/test_executedinstruction.py .                   [ 64%]
    tests/testcase/execution/test_executioncontext.py ...                    [ 64%]
    tests/testcase/execution/test_executionresult.py .........               [ 64%]
    tests/testcase/execution/test_executiontrace.py ...                      [ 64%]
    tests/testcase/execution/test_moduleprovider.py ..........               [ 65%]
    tests/testcase/execution/test_outputsuppression.py ............          [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor.py ......       [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_differential.py . [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_subprocesstestcaseexecutor_integration.py s [ 65%]
    s                                                                        [ 65%]
    tests/testcase/execution/test_testcaseexecutor_integration.py .......... [ 65%]
                                                                             [ 65%]
    tests/testcase/execution/test_typetracing.py .........                   [ 66%]
    tests/testcase/export/test_export.py ............................        [ 66%]
    tests/testcase/statements/test_assignmentstatement.py ...............    [ 67%]
    tests/testcase/statements/test_collectionstatements.py .........         [ 67%]
    tests/testcase/statements/test_fieldstatement.py ................        [ 67%]
    tests/testcase/statements/test_parameterizedstatements.py .............. [ 68%]
    ...........................                                              [ 68%]
    tests/testcase/statements/test_primitivestatements.py .................. [ 69%]
    ........................................................................ [ 71%]
    ........................................................................ [ 73%]
    ...................                                                      [ 73%]
    tests/testcase/test_ast_assign_statement.py ................             [ 73%]
    tests/testcase/test_benchmark.py ...                                     [ 73%]
    tests/testcase/test_defaulttestcase.py ................................. [ 74%]
    .............                                                            [ 75%]
    tests/testcase/test_llmlocalsearch.py ....                               [ 75%]
    tests/testcase/test_localsearch.py ..................................... [ 76%]
    ........................................................................ [ 78%]
    .................................                                        [ 78%]
    tests/testcase/test_localsearchtimer.py ...                              [ 78%]
    tests/testcase/test_statement_to_ast.py ................................ [ 79%]
    .....................                                                    [ 80%]
    tests/testcase/test_testcase_integration.py ...........                  [ 80%]
    tests/testcase/test_testcase_to_ast_integration.py ........              [ 80%]
    tests/testcase/test_testfactory.py ..................................... [ 81%]
    ................................................                         [ 82%]
    tests/testcase/variable/test_variablereference.py ...................... [ 83%]
    ...................                                                      [ 83%]
    tests/utils/generic/test_genericaccessibleobject.py .................... [ 84%]
    ...........                                                              [ 84%]
    tests/utils/pynguinml/test_ml_parsing_utils.py ......................... [ 85%]
    ...........................................                              [ 86%]
    tests/utils/pynguinml/test_ml_testfactory_utils.py ..........            [ 86%]
    tests/utils/pynguinml/test_ml_testing_resources.py ..................... [ 87%]
    .                                                                        [ 87%]
    tests/utils/pynguinml/test_mlparameter.py ...........                    [ 87%]
    tests/utils/pynguinml/test_np_rng.py .                                   [ 87%]
    tests/utils/pynguinml/test_pynguinml_integration.py s                    [ 87%]
    tests/utils/stats/test_outputvariablefactory.py ...................      [ 88%]
    tests/utils/stats/test_runtimevariable.py ..                             [ 88%]
    tests/utils/stats/test_searchstatistics.py .........x...                 [ 88%]
    tests/utils/stats/test_statistics.py .                                   [ 88%]
    tests/utils/stats/test_statisticsbackend.py ...                          [ 88%]
    tests/utils/test_atomicinteger.py F..                                    [ 88%]
    tests/utils/test_collection_utils.py .                                   [ 88%]
    tests/utils/test_configuration_writer.py ...............                 [ 89%]
    tests/utils/test_controlflowdistance.py ..................               [ 89%]
    tests/utils/test_exceptions.py ......                                    [ 89%]
    tests/utils/test_execution_recorder.py ....                              [ 89%]
    tests/utils/test_fandango_faker_utils.py ..                              [ 89%]
    tests/utils/test_fs_isolation.py ....................................... [ 90%]
    ...........                                                              [ 91%]
    tests/utils/test_llm.py .                                                [ 91%]
    tests/utils/test_logging_utils.py ......                                 [ 91%]
    tests/utils/test_mirror.py .                                             [ 91%]
    tests/utils/test_mutation_utils.py ..                                    [ 91%]
    tests/utils/test_namingscope.py ..........................               [ 92%]
    tests/utils/test_orderedset.py ......................................... [ 93%]
    ......................                                                   [ 93%]
    tests/utils/test_randomness.py ......................                    [ 94%]
    tests/utils/test_report.py ..........                                    [ 94%]
    tests/utils/test_string_subtype_integration.py .                         [ 94%]
    tests/utils/test_type_utils.py ......................................... [ 95%]
    .....................................................                    [ 96%]
    tests/utils/test_typeevalpy_integration.py ......                        [ 97%]
    tests/utils/test_typeevalpy_json_schema.py ....................          [ 97%]
    tests/utils/test_typetracing.py ........................................ [ 98%]
    ..........................................................               [100%]

    =================================== FAILURES ===================================
    ___________________________________ test_inc ___________________________________

    atomic_integer_null = <pynguin.utils.atomicinteger.AtomicInteger object at 0x13901cb50>

        def test_inc(atomic_integer_null):
            assert atomic_integer_null.inc() == 1
            atomic_integer_null.inc()
    >       assert atomic_integer_null.value == 3
    E       assert 2 == 3
    E        +  where 2 = <pynguin.utils.atomicinteger.AtomicInteger object at 0x13901cb50>.value

    tests/utils/test_atomicinteger.py:25: AssertionError
    =========================== short test summary info ============================
    FAILED tests/utils/test_atomicinteger.py::test_inc - assert 2 == 3
    ============ 1 failed, 3930 passed, 3 skipped, 2 xfailed in 32.07s =============
""".trimIndent()