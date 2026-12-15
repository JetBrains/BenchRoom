package org.jetbrains.research.benchmark.assistant.agent.micro.execution

import org.jetbrains.research.benchmark.assistant.util.testoutput.TestOutput

/** Why a task was rejected. [toString] is the key the run statistics count rejections by. */
sealed class RejectionReason(val comments: String) {

    data object Timeout : RejectionReason("Execution validation timed out") {
        override fun toString(): String = "timeout"
    }

    data class Unexpected(val cause: Throwable) :
        RejectionReason(cause.message ?: cause::class.simpleName ?: "Unknown") {
        override fun toString(): String = "unexpected:${cause::class.simpleName ?: "Unknown"}"
    }

    /** The base commit is not in the image and could not be fetched: the task fails without another attempt. */
    data class CommitNotFetchable(val error: String) : RejectionReason(error) {
        override fun toString(): String = "commit_not_fetchable"
    }

    /** The preset's git credential for the task's host lacks a variable on the host: the task fails without another attempt. */
    data class GitCredentialMissing(val error: String) : RejectionReason(error) {
        override fun toString(): String = "git_credential_missing"
    }

    data object TestPatchHasNoTests : RejectionReason(testPatchIncludesNoTestsComment) {
        override fun toString(): String = "test_patch_no_tests"
    }

    data class TestPatchApplicationFailed(val error: String) :
        RejectionReason("$testPatchApplicationFailedComment: $error") {
        override fun toString(): String = "test_patch_application_failed"
    }

    data class TestPatchApplicationFailedAfterRevert(val error: String) :
        RejectionReason("$testPatchAfterRevertApplicationFailedComment: $error") {
        override fun toString(): String = "test_patch_application_failed_after_revert"
    }

    data class CodePatchApplicationFailed(val error: String) :
        RejectionReason("$codePatchApplicationFailedComment: $error") {
        override fun toString(): String = "code_patch_application_failed"
    }

    data class ProjectSetupFailed(val explanation: String) : RejectionReason(projectSetupFailedComment) {
        override fun toString(): String = "project_setup_failed:$explanation"
    }

    data object NoTestsFound : RejectionReason(noTestsFoundComment) {
        override fun toString(): String = "no_tests_found"
    }

    data class TestsFailingAfterCodePatch(val failingTests: List<TestExecutionResult>) :
        RejectionReason(
            buildString {
                append(testsFailingAfterCodePatchComment)
                // ERROR is a classified run (a test errored, or the build broke). UNKNOWN is either a command that never ran or output no classifier could classify.
                val failed = failingTests.filter { it.result == TestOutput.FAILING }
                val errored = failingTests.filter { it.result == TestOutput.ERROR }
                val unclassified = failingTests.filter { it.result == TestOutput.UNKNOWN }
                if (failed.isNotEmpty()) append(". Ran and failed: $failed")
                if (errored.isNotEmpty()) append(". Ran and errored: $errored")
                if (unclassified.isNotEmpty()) append(". Did not run or output could not be classified: $unclassified")
            }
        ) {
        override fun toString(): String = "tests_failing_after_code_patch"
    }

    data object TestsFailedToCompile : RejectionReason(testsFailedToCompileComment) {
        override fun toString(): String = "tests_failed_to_compile"
    }

    data object AllTestsPassingWithoutCodePatch : RejectionReason(allTestsPassingWithoutCodePatchComment) {
        override fun toString(): String = "all_tests_passing_without_code_patch"
    }

    data object NoFailToPassTests : RejectionReason(noFailToPassTestsComment) {
        override fun toString(): String = "no_fail_to_pass_tests"
    }

    data object PatchIsEmpty : RejectionReason(patchIsEmptyComment) {
        override fun toString(): String = "patch_is_empty"
    }

    data class BuildFailedAfterPatch(val explanation: String) : RejectionReason(buildFailedAfterPatchComment) {
        override fun toString(): String = "build_failed_after_patch:$explanation"
    }

    data object CleanFailed : RejectionReason(cleanFailedComment) {
        override fun toString(): String = "clean_failed"
    }
}
