# Contributing to BenchRoom

## Current state of the project

BenchRoom was developed as an internal tool and is published as a source-only snapshot (see the
[README](README.md)). Two things follow for contributors:

- The `core` and `collection-pipeline` modules do not compile yet, because some model identifiers
  are unresolved. Changes that restore the build are especially welcome.
- There is no CI yet. A maintainer checks each pull request by hand.

## Extending BenchRoom

These guides describe the common extension points:

- [Adding a repository or change filter](docs/adding_filters.md)
- [Adding a project metadata provider](docs/adding_project_metadata_provider.md)
- [Adding a Dockerfile for a language](docs/add_dockerfile.md)
- [Adding image bake preparation steps](docs/adding_image_bake_prep_steps.md)

## License

BenchRoom is released under the [MIT License](LICENSE). Contributions are accepted under the same
license.
