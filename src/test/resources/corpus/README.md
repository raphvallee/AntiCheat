# Regression corpus

Traces of legit play that once caused a false positive, replayed by `VanillaCorpusTest` on every
`./gradlew test`. See `docs/false-positive-testing.md`, section 3.

- One folder per label: `verified-vanilla`, `tester-modded`, `staff-vouched`, `reported-fp` (must replay with no
  flag, setback, check failure or near miss), `canary` (must flag).
- Add a trace with `./gradlew corpusPromote --args="<trace> <label>"`. It is pseudonymised on the way in.
- A false positive that is not fixed yet goes in with `--quarantine <issue> --until <yyyy-mm-dd>`: its
  `<name>.expect.json` makes the test skip it until that date. Delete the file once the fix is in; the test fails
  when a quarantined trace already replays clean.
- `./gradlew replayCompare` replays the whole corpus and prints the triggers per check, live and now.
