---
name: write-tests
description: Write good tests using the project-specific guidelines.
---

# Test Writing Guidelines

Use these rules when deciding **how to structure tests and when to use test doubles**.

---

# 1. Prefer Real Implementations

Use real implementations when they are:

- **Fast** (small runtime cost per test)
- **Deterministic** (no flakiness from time, network, randomness, etc.)
- **Easy to construct** (dependencies are simple or provided via DI/factories)

Real implementations provide the **highest confidence** because tests execute the same code used in production.

---

# 2. Use Fakes When Real Implementations Are Impractical

Use a **fake** when:

- The real implementation is **too slow or external**
- Tests require **stateful behavior** (save → read, etc.)
- You want realistic behavior without external dependencies

A fake should:

- Implement the **same API**
- Preserve the **same API contract**
- Maintain **state when appropriate**

Example: in-memory database or file system.

---

# 3. Use Stubbing Sparingly

Use **stubs** only when you must force a dependency to return a specific value or error.

Good uses:

- Triggering rare error paths
- Returning specific values required for a test scenario
- Simulating responses that are hard to produce otherwise

Guidelines:

- Keep stubs **minimal**
- Each stub should **directly support a test assertion**
- Prefer **1–2 stubs per test**

Avoid stubbing when:

- The behavior depends on the **real contract** of the dependency
- Many functions must be stubbed to make the test work

Excessive stubbing leads to **brittle tests** and **leaks implementation details**.

---

# 4. Prefer State Testing Over Interaction Testing

Whenever possible, verify behavior using **state**.

Example checks:

- Returned values
- Data stored in a database
- State changes in the system

State testing validates **what the system does**, not **how it does it**.

### Example

❌ **Avoid interaction testing for database reads/writes**

```kotlin
@Test
fun `save user calls user repository save method`() {
    val repo = UserRepository(mockDatabase)

    repo.saveUser(User("123", "Alice"))

    // This only verifies that the method was called,
    // not that the user was actually stored.
    verify(mockDatabase).save(any())
}
```

This test only checks that `save()` was called. It does **not verify that the data was actually persisted**.

---

✅ **Prefer state testing**

```kotlin
@Test
fun `saved user can bre read back`() {
    val db = InMemoryDatabase()
    val repo = UserRepository(db)

    val user = User("123", "Alice")

    repo.saveUser(user)

    val storedUser = repo.getUser("123")

    assertThat(storedUser).isEqualTo(user)
}
```

This test verifies the **observable behavior**:  
after saving a user, reading it returns the same value.

---

# 5. Use Interaction Testing Only When Necessary

Use interaction verification (`verify`, call counts, etc.) only when:

- You must confirm a **state-changing side effect**
- **Call ordering or frequency** matters
- State verification is **not possible**

Examples:

- Ensuring an email was sent
- Ensuring a cache prevents repeated DB calls
- Ensuring a write operation occurs exactly once

Avoid interaction testing when verifying:

- Data retrieval calls (`getUser`, `readFile`)
- Which implementation was used internally

Interaction tests expose implementation details and tend to be **fragile**.

---

# 6. Avoid Overspecification

Interaction tests should verify **only what matters**.

Bad:

- Verifying every argument
- Verifying unrelated method calls

Good:

- Verify only the arguments relevant to the behavior under test
- Use matchers like `any()` for irrelevant values

Overspecification causes tests to break during harmless refactors.

---

# 7. Keep Tests Focused

Each test should verify **one behavior**.

Warning signs:

- Many stubs
- Many interaction verifications
- Complex setup logic

If this happens:

- Refactor the test
- Consider introducing a **fake**
- Simplify the system under test

---

# 8. Do Not Default to Mocking Frameworks

Mocking frameworks make test doubles easy to create, but overuse leads to:

- Hard-to-read tests
- Duplication of production behavior
- Refactoring friction

Use them only for:

- Targeted stubbing
- Minimal interaction verification

Do **not** use them as the default substitute for real implementations. 
If you must mock, consider refactoring the code itself.

---

# 9. Test double decision Checklist

When writing a new test:

1. Can I use the **real implementation** safely?  
   → Yes: use it.

2. Is the real implementation **slow or external**?  
   → Use a **fake** if available.

3. No fake available?  
   → Consider adding one or requesting one from the API owner.

4. Need a specific return value or error?  
   → Use **minimal stubbing**.

5. Need to verify side effects or call counts?  
   → Use **interaction testing**, but only as a last resort.

# 10. Instantiating complex objects in tests

Instantiate objects and methods with many parameters with a default factory. 
Check the `TestDataFactory` and add additional methods if necessary.
If you are instantiating the same class under test in with different parameters, define a method with default parameters in the test class. Example:


```kotlin
private fun executionValidator(
   result: ExecutionValidationResult = ExecutionValidationResult.Rejected("Test Comment"),
   dockerConfig: DockerConfig = DockerConfigs.lightWeightConfig,
   containerService: DockerContainerService = mockk<DockerContainerService>(relaxed = true),
   fakeAgentDelay: Duration = Duration.ZERO,
   cloneMethod: CloneMethod = CloneMethod.HTTP,
   timeout: Duration = 30.minutes
) = ExecutionValidator(
   dockerConfig = dockerConfig,
   containerService = containerService,
   executionValidationAgent = FakeExecutionValidationAgent(result, fakeAgentDelay, cloneMethod),
   cloneMethod = cloneMethod,
   timeout = timeout
)
```

Instead of instantiating the `ExecutionValidator` directly in every test, tests can call this method and only specify the parameters necessary to this test.

---

# 11. Private utility functions

Do not individually test a bunch of utility functions that would otherwise be private. Instead, use the public API of the class under test.
This ensures maintainability and robustness against behavior-preserving refactorings.

---

# Guiding Principle

Prefer **realism over isolation**.
