# QALIPSIS

![CI](https://github.com/qalipsis/qalipsis-oss/actions/workflows/gradle-master.yml/badge.svg)

## Run an instance of QALIPSIS locally

Read the instructions in [deployment/index.html](./deployment/index.html).

## Build the project in a prepared Docker image

1. Start at the root of the project
1. Create the builder image: `docker build ./docker/builder -t aerisconsulting/openjdk:11`
1. Start the builder image in your local folder:
    1. For Unix-like systems: `docker run -it --rm -v $(pwd):/scripts -w /scripts aerisconsulting/openjdk:11 bash`
    1. For Windows: `docker run -it --rm -v %CD%:/scripts -w /scripts aerisconsulting/openjdk:11 bash`
1. Now you are "in" the builder image, execute Gradle with the tasks you need: `./gradlew clean asciidoctor assemble`

   **Windows only**: Ensure that git is **not** converting line endings of gradlew from Unix style (LF) to Windows
   style (CRLF), otherwise the builder will fail when executing `./gradlew`. Automatic conversion can be disabled
   via `git config core.autocrlf false`.
1. Avoid to restart your image too often in order to keep the Gradle / Maven cache. You can also map the folders between
   your machine and the container and add limits to the CPU and memory to verify that the tests pass under constrained
   resources:
    1. For Unix-like
       systems: `docker run -it --rm --cpus=2 --memory=4g -v $(pwd):/scripts -v $HOME/.m2:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock -w /scripts aerisconsulting/openjdk:11 bash`
    1. For
       Windows: `docker run -it --rm --cpus=2 --memory=4g -v %CD%:/scripts -v %USERPROFILE% /.m2:/root/.m2 -w /scripts aerisconsulting/openjdk:11 bash`  

## Native executables

The module `:qalipsis-native` compiles two GraalVM native executables for Linux, `qalipsis` (standalone runtime with a sample
scenario) and `qalipsis-head` (head alone), and runs them in containers.

The compilation takes several minutes and up to 12 GB of memory. It is done by the GitHub workflow _Native executables_,
for amd64 and arm64:

- on demand: start the workflow manually, with the option to publish the Docker image, or set the label `native` on a
  pull request (remove and set it again to restart it);
- when a version is released: the image is then published.

Both executables are packaged in the image `ghcr.io/qalipsis/qalipsis-native:<version>`, for
both architectures. It starts `qalipsis` by default; use the entry point `/app/qalipsis-head` to start the head alone.

The workflow also compiles `qalipsis` for Windows (amd64) and macOS (arm64), as the artifacts `qalipsis-windows-amd64` and
`qalipsis-macos-arm64` of its run. They are only verified with an automatically started campaign, because these runners do
not provide Docker.

A class only used by reflection (model read or written as JSON or displayed by a template, class or resource loaded by
name) has to be registered in the file `META-INF/native-image/<group>/<artifact>/reachability-metadata.json` of its
module. `NativeMetadataTest`, part of the usual tests, lists the introspected models that are missing.
