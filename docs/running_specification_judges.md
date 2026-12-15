# Running the Specification Judges

This guide describes intended use in a runnable build. The current source-only snapshot is not supported as a runnable release.

The specification judges evaluate the quality of collected tasks along two dimensions:
- **Underspecification**: Is the problem statement specific enough to derive the patch from?
- **Test overspecification**: Are the tests too narrow or unrelated to the problem statement?

Both judges assign a severity of `NONE`, `LOW`, `MEDIUM`, or `HIGH`. Tasks rated `MEDIUM` or `HIGH` on either dimension are candidates for filtering out.

Run both judges on a dataset using the `runSpecificationJudges` Gradle task:

```bash
./gradlew runSpecificationJudges --args="--input <input.json> --output <output.json> --judges both"
```

To run a single judge:

```bash
./gradlew runSpecificationJudges --args="--input <input.json> --output <output.json> --judges underspecification"
./gradlew runSpecificationJudges --args="--input <input.json> --output <output.json> --judges overspecification"
```

**Options:**

| Option | Description | Default |
|---|---|---|
| `--input` | Path to a JSON file containing SWE tasks | required |
| `--output` | Path to write the results JSON | required |
| `--judges` | Which judges to run: `both`, `underspecification`, `overspecification` | `both` |
| `--concurrency` | Max number of tasks evaluated concurrently | `20` |
| `--retries` | Max retry attempts per task on failure | `3` |

**Output format:**

When `--judges both`, results are written as a combined JSON map:
```json
{
  "owner_repo_123": {
    "underspecification": "LOW",
    "testOverspecification": "MEDIUM"
  }
}
```

When running a single judge, results are a flat `Map<instanceId, severity>`:
```json
{
  "owner_repo_123": "LOW"
}
```

**Configuration note:** A future runnable build needs an operator-configured LiteLLM-compatible endpoint and API key (`LITELLM_BASE_URL` and `LITELLM_API_KEY`). This snapshot does not select model identifiers.
