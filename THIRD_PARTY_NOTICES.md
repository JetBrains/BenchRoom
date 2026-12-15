# Third-party notices

BenchRoom's own code is released under the [MIT License](LICENSE). This file lists material in the
repository that was copied from other projects. That material stays under its own license, the
Apache License 2.0, whose text is in [`LICENSES/Apache-2.0.txt`](LICENSES/Apache-2.0.txt). The last
section records how the project logo was made.

## Task records in the test fixtures

Some tests read task records made from real changes in open-source projects. A record holds a code
patch, a test patch, the text of the issue the change resolves, and metadata. The records are in
these files under `core/src/test/resources/`:

- `test-dataset-swe.json`
- `test-dataset-swe-java.json`
- `test-dataset-swe-with-optional-fields.json`
- `test-dataset-dpaia.json`
- `patch_diffs/zxing__zxing-1870/` (`code_patch.diff`, `test_patch.diff`, `full_patch.diff`)

| Task ID | Upstream repository | Change and issue | Base commit | Fixture files |
|---|---|---|---|---|
| `apache__dubbo-11781` | [apache/dubbo](https://github.com/apache/dubbo) | [PR 11781](https://github.com/apache/dubbo/pull/11781), [issue 11767](https://github.com/apache/dubbo/issues/11767) | `16c61c53c6caf8ac5710f85ce7ddb2592da52dc3` | `test-dataset-swe.json`, `test-dataset-swe-java.json`, `test-dataset-swe-with-optional-fields.json` |
| `fasterxml__jackson-core-1172` | [FasterXML/jackson-core](https://github.com/FasterXML/jackson-core) | [PR 1172](https://github.com/FasterXML/jackson-core/pull/1172), [issue 1168](https://github.com/FasterXML/jackson-core/issues/1168) | `fb695545312cc2340604e61642f36138152fba93` | `test-dataset-swe.json`, `test-dataset-swe-java.json` |
| `fasterxml__jackson-databind-2002` | [FasterXML/jackson-databind](https://github.com/FasterXML/jackson-databind) | [PR 2002](https://github.com/FasterXML/jackson-databind/pull/2002), [issue 2001](https://github.com/FasterXML/jackson-databind/issues/2001) | `5c95315ffbaf6f64bd3a2970a001ecce51c10032` | `test-dataset-swe.json`, `test-dataset-swe-java.json` |
| `googlecontainertools__jib-4035` | [GoogleContainerTools/jib](https://github.com/GoogleContainerTools/jib) | [PR 4035](https://github.com/GoogleContainerTools/jib/pull/4035), [issue 4032](https://github.com/GoogleContainerTools/jib/issues/4032) | `934814cc5a2f8d22af8644aabe0d2a2e803818cd` | `test-dataset-swe.json`, `test-dataset-swe-java.json` |
| `zxing_zxing_1870` | [zxing/zxing](https://github.com/zxing/zxing) | [PR 1870](https://github.com/zxing/zxing/pull/1870), [issue 1818](https://github.com/zxing/zxing/issues/1818) | `474f4bb5a0c5ca0f200df4a8cafc1b99c8f24397` | `test-dataset-swe.json`, `test-dataset-swe-java.json`, `patch_diffs/zxing__zxing-1870/` |
| `dpaia__spring__petclinic-14` | [dpaia/spring-petclinic](https://github.com/dpaia/spring-petclinic), a fork of [spring-projects/spring-petclinic](https://github.com/spring-projects/spring-petclinic) | [issue 14](https://github.com/dpaia/spring-petclinic/issues/14) | `74efaff2c18d22c0962d87eb0cd017f1749d4c39` | `test-dataset-dpaia.json` |

All six upstream repositories are licensed under the Apache License 2.0.

### Code patches

The `patch` and `test_patch` fields and the `.diff` files contain source code from the upstream
repositories. The copyright belongs to the upstream authors. The fixtures hold excerpts in diff
form, not whole files, so the license headers of the upstream files are usually outside the copied
lines. The complete files, with their headers, are in the upstream repository at the base commit
given in the table.

Changes made for BenchRoom: each change is stored as a diff together with BenchRoom's task
metadata, and the `googlecontainertools__jib-4035` record is shortened to the first line of each
diff and the beginning of the issue title.

### Issue text

The `problem_statement` and `hints_text` fields quote the upstream issue and the discussion under
it. The people who wrote that text keep their rights to it. It is reproduced here only as test
input, with a link to the source in the table. If you wrote any of it and want it removed, open an
issue in this repository.

### Related public dataset

The Dubbo, Jackson, and Jib records are also published, under the same task IDs, in the
[Multi-SWE-bench Java dataset](https://huggingface.co/datasets/Daoguang/Multi-SWE-bench)
([arXiv:2408.14354](https://arxiv.org/abs/2408.14354)). Its dataset card states the Apache
License 2.0.

### Upstream NOTICE files

Apache Dubbo, `NOTICE` at the base commit:

```text
Apache Dubbo
Copyright 2018-2023 The Apache Software Foundation

This product includes software developed at
The Apache Software Foundation (http://www.apache.org/).

This product contains code form the Netty Project:

The Netty Project
=================
Please visit the Netty web site for more information:
  * http://netty.io/

Copyright 2014 The Netty Project
```

Jackson, from `src/main/resources/META-INF/jackson-core-NOTICE` in jackson-core at the base commit.
The rest of that file concerns a bundled library that the fixtures do not contain:

```text
# Jackson JSON processor

Jackson is a high-performance, Free/Open Source JSON processing library.
It was originally written by Tatu Saloranta (tatu.saloranta@iki.fi), and has
been in development since 2007.
It is currently developed by a community of developers.

## Copyright

Copyright 2007-, Tatu Saloranta (tatu.saloranta@iki.fi)
```

The notice file of jackson-databind at its base commit describes the project in similar words and
has no copyright line.

ZXing's `NOTICE` file holds notices for Barcode4J and JCommander only. The fixtures contain no
code from either, so those notices are not reproduced. Jib and Spring PetClinic have no `NOTICE`
file in the repository root.

## Gradle wrapper

`gradlew`, `gradlew.bat`, and `gradle/wrapper/gradle-wrapper.jar` are the wrapper of the
[Gradle Build Tool](https://github.com/gradle/gradle), licensed under the Apache License 2.0.
The scripts carry their own copyright and license header.

## Logo

`frontend/src/assets/logo.svg` is not third-party material; it is listed here to record its origin.
Iurii Zaitsev, one of the [contributors](CONTRIBUTORS.md), generated the image for BenchRoom with
an OpenAI model. It is part of the project and is covered by the project's [MIT License](LICENSE).
