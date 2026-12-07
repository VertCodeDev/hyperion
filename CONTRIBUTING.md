# Contributing to Hyperion

Thanks for helping out. Here is how to get a change in.

## Before you start

- For a bug, open an issue with the bug report template first.
- For a bigger change or a new feature, open an issue to talk about the approach before you write
  the code.
- Small fixes (typos, docs, clear bugs) can go straight to a pull request.

## Building

You need Java 21 and Java 25. Gradle downloads both if they are missing.

```
./gradlew build
```

The plugin jar ends up in `modules/paper/build/libs/`.

## Pull requests

- Keep each pull request about one thing.
- Add or update tests for what you change.
- Keep it fast: Hyperion runs on busy servers, so watch the main thread and allocations.
- Make sure it works on Paper and on Folia/Canvas.
- Use short [conventional commit](https://www.conventionalcommits.org/) messages, for example
  `fix(animation): keep the loop point after a reload`.
- Update the README or the wiki when you change how something is used.

## License

Hyperion is licensed under the [MIT License](LICENSE). By sending a pull request you agree that
your change is released under the same license.
