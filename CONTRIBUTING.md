# Build bacnet-cli and report issues

## Build from source

You need JDK 21 or later and Maven 3.9 or later.

1. Clone `bacnet-java-common`, `bacnet-java-client`, `bacnet-java-server` and `bacnet-cli` into the same parent
   directory. The builds find each other by this layout.
2. In `bacnet-java-common`, run `mvn -B install`.
3. In `bacnet-java-client`, run `mvn -B install`.
4. In `bacnet-java-server`, run `mvn -B install`.
5. In `bacnet-cli`, run `mvn -B verify`.

The build compiles the code, runs the tests, measures the test coverage and runs SpotBugs. A failure in one of these
steps stops the build. The build writes two jars in `target/`: `bacnet-cli-<version>.jar`, which needs the libraries
and picocli on the class path, and `bacnet-cli-<version>-all.jar`, which runs alone with `java -jar`.

## Run the tests

Run `mvn -B verify` in the repository.

- The tests do not need a network.
- Some tests check the project's own records, which are not part of the source release. The build reports these
  tests as skipped.

## Report a bug or ask for a feature

Open an issue in the GitHub repository. For a bug, give:

1. The output of `bacnet version`.
2. The command line, what you expected and what happened. Add the output of the command with `--output json` if it
   has one.
3. The device or software at the other end, and a packet capture if you have one. Remove passwords and site data.

For a vulnerability, do not open an issue. Read [SECURITY.md](SECURITY.md).

## Code contributions

The project does not accept code contributions. Pull requests are closed without a review. Describe the problem or
the feature in an issue instead.
