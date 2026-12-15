# Converting to Harbor Format

This guide describes intended use in a runnable build; the current source-only snapshot is not supported as a runnable release.
The converter below is for a JSON dataset file.

The source snapshot does not provide a supported launch configuration. When a compatible runnable
build is available, invoke `SweToHarborConverter` with these arguments:

```
--input  <path-to-dataset.json>
--output <output-directory>
--fallback-image-url-format <template>   # optional; used when a task has no Docker image URL
```

Supported placeholders for `--fallback-image-url-format`: `{instance_id}`, `{repo}`, `{base_commit}`, `{version}`.