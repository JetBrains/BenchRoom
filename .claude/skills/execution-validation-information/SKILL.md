---
name: execution-validation-information
description: Gain an understanding of anything related to execution validation.
---

### Summary

Execution validation is a crucial part of validating an SWE-Bench task. We need to make sure that the tests are executable, and that fail-to-pass tests exist.
We use an AI agent (`ExecutionValidationAgent`) to do this. The `ExecutionValidator` calls this agent to validate the task.
The agent uses the `ExecutionValidationStrategy` under the to determine how to validate the task. This strategy contains the following steps:

## Steps

1. Check out base commit.
2. Apply both patches from the SWE-Bench task.
3. Agentic loop where the agent explores the project and tries to set it up. Once it is able to run the tests from the test patch, the project is considered set up.
4. Revert to the base commit
5. Apply the test patch
6. Run the tests. If the tests dont compile or all tests pass, we reject the task, since there is no fail-to-pass test.
7. Otherwise, we accept the task.

If there is anything unclear to you, ask a question instead of guessing and moving on to implementation.



