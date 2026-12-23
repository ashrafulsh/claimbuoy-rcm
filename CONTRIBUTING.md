# Contributing

1. Branch from `dev`. Pull requests go to `dev`; nobody pushes to it directly.
2. Write the test first and see it fail.
3. Run `scripts/check.sh` before you push. CI runs the same groups; `refused_words` compares with a local list and does nothing without one.
4. One subject per pull request, small enough to read in one sitting.

## What the build refuses

- A `domain` package that uses anything but the JDK, or `double` and `float` for amounts.
- One service that uses the code of another.
- Time that does not come from the injected `Clock`.
- Comments in Java, SQL, YAML, shell and Python. Put the intent into names, types and tests.
- An action without a commit SHA, an image without a digest, a published port outside 21400 to 21450 or not on `127.0.0.1`.
- Less than 80% of the lines of a module covered by its tests.

Java is formatted by google-java-format: `./mvnw spotless:apply`. A database change is a new Flyway file; a merged file is never edited.
